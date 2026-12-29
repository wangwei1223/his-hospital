package com.his.common.crypto;

import org.bouncycastle.crypto.digests.SM3Digest;
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator;
import org.bouncycastle.crypto.macs.HMac;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.util.encoders.Hex;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Security;
import java.util.Base64;

/**
 * 国密算法工具（等保三级 / 商用密码要求）：
 * <ul>
 *   <li>SM4-CBC 加密敏感字段，每个值随机 IV，存储格式 base64(iv || 密文)</li>
 *   <li>HMAC-SM3 生成检索摘要，用于身份证号、手机号查重与精确检索</li>
 *   <li>PBKDF2-HMAC-SM3 加盐迭代摘要存储口令</li>
 * </ul>
 */
@Component
public class SmCrypto {
    static { if (Security.getProvider("BC") == null) Security.addProvider(new BouncyCastleProvider()); }

    private static final String PWD_SCHEME = "pbkdf2-sm3";
    private static final int PWD_ITERATIONS = 100_000;
    private final SecureRandom random = new SecureRandom();
    private final byte[] sm4Key;
    private final byte[] hmacKey;

    public SmCrypto(CryptoProperties props) {
        if (props.sm4Key() == null || props.sm4Key().length() != 32)
            throw new IllegalStateException("his.crypto.sm4-key must be 32 hex chars");
        if (props.hmacKey() == null || props.hmacKey().isBlank())
            throw new IllegalStateException("his.crypto.hmac-key must be set");
        this.sm4Key = Hex.decode(props.sm4Key());
        this.hmacKey = props.hmacKey().getBytes(StandardCharsets.UTF_8);
    }

    public String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return null;
        try {
            byte[] iv = new byte[16];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("SM4/CBC/PKCS7Padding", "BC");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(sm4Key, "SM4"), new IvParameterSpec(iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("SM4 encrypt failed", e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) return null;
        try {
            byte[] all = Base64.getDecoder().decode(stored);
            Cipher c = Cipher.getInstance("SM4/CBC/PKCS7Padding", "BC");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(sm4Key, "SM4"), new IvParameterSpec(all, 0, 16));
            return new String(c.doFinal(all, 16, all.length - 16), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("SM4 decrypt failed", e);
        }
    }

    /** 通用 HMAC-SM3（十六进制小写），用于接口报文签名等。 */
    public static String hmacSm3Hex(byte[] key, String data) {
        HMac mac = new HMac(new SM3Digest());
        mac.init(new KeyParameter(key));
        byte[] in = data.getBytes(StandardCharsets.UTF_8);
        mac.update(in, 0, in.length);
        byte[] out = new byte[mac.getMacSize()];
        mac.doFinal(out, 0);
        return Hex.toHexString(out);
    }

    /** 防篡改校验码：HMAC-SM3（密钥在服务端），原样计算、不做大小写或空白处理。 */
    public String mac(String data) {
        HMac mac = new HMac(new SM3Digest());
        mac.init(new KeyParameter(hmacKey));
        byte[] in = data.getBytes(StandardCharsets.UTF_8);
        mac.update(in, 0, in.length);
        byte[] out = new byte[mac.getMacSize()];
        mac.doFinal(out, 0);
        return Hex.toHexString(out);
    }

    /** 检索摘要：同一明文得到同一摘要，不可逆。空值返回 null。 */
    public String hash(String plain) {
        if (plain == null || plain.isBlank()) return null;
        HMac mac = new HMac(new SM3Digest());
        mac.init(new KeyParameter(hmacKey));
        byte[] in = plain.trim().toUpperCase().getBytes(StandardCharsets.UTF_8);
        mac.update(in, 0, in.length);
        byte[] out = new byte[mac.getMacSize()];
        mac.doFinal(out, 0);
        return Hex.toHexString(out);
    }

    public String hashPassword(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        byte[] dk = pbkdf2(password, salt, PWD_ITERATIONS);
        return PWD_SCHEME + "$" + PWD_ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt)
                + "$" + Base64.getEncoder().encodeToString(dk);
    }

    public boolean verifyPassword(String password, String stored) {
        if (password == null || stored == null) return false;
        String[] p = stored.split("\\$");
        if (p.length != 4 || !PWD_SCHEME.equals(p[0])) return false;
        byte[] salt = Base64.getDecoder().decode(p[2]);
        byte[] expected = Base64.getDecoder().decode(p[3]);
        return MessageDigest.isEqual(expected, pbkdf2(password, salt, Integer.parseInt(p[1])));
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        PKCS5S2ParametersGenerator g = new PKCS5S2ParametersGenerator(new SM3Digest());
        g.init(password.getBytes(StandardCharsets.UTF_8), salt, iterations);
        return ((KeyParameter) g.generateDerivedParameters(256)).getKey();
    }
}
