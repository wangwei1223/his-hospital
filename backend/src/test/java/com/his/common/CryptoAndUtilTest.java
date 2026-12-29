package com.his.common;

import com.his.common.crypto.CryptoProperties;
import com.his.common.crypto.SmCrypto;
import com.his.common.util.IdCard;
import com.his.common.util.PhoneNo;
import com.his.common.util.Masking;
import com.his.common.util.Pinyin;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class CryptoAndUtilTest {
    private final SmCrypto crypto = new SmCrypto(new CryptoProperties("0123456789abcdeffedcba9876543210", "test-key"));

    @Test
    void sm4RoundTripUsesRandomIv() {
        String a = crypto.encrypt("110105194912310021"), b = crypto.encrypt("110105194912310021");
        assertNotEquals(a, b, "same plaintext must give different ciphertext");
        assertEquals("110105194912310021", crypto.decrypt(a));
        assertNull(crypto.encrypt(""));
        assertNull(crypto.decrypt(null));
    }

    @Test
    void hashIsStableAndCaseInsensitive() {
        assertEquals(crypto.hash("11010519491231002x"), crypto.hash(" 11010519491231002X "));
        assertNotEquals(crypto.hash("a"), crypto.hash("b"));
        assertNull(crypto.hash(" "));
    }

    @Test
    void passwordHashVerifies() {
        String h = crypto.hashPassword("Abc@12345");
        assertTrue(h.startsWith("pbkdf2-sm3$"));
        assertTrue(crypto.verifyPassword("Abc@12345", h));
        assertFalse(crypto.verifyPassword("Abc@12346", h));
        assertFalse(crypto.verifyPassword("Abc@12345", "garbage"));
    }

    @Test
    void idCardValidation() {
        assertTrue(IdCard.isValid("11010519491231002X"));
        assertTrue(IdCard.isValid("11010519491231002x"));
        assertFalse(IdCard.isValid("110105194912310021"), "bad check digit");
        assertFalse(IdCard.isValid("110105194913310020"), "bad month");
        assertFalse(IdCard.isValid("1101051949123100"), "too short");
        assertFalse(IdCard.isValid("990105194912310026"), "unknown province 99");
        assertTrue(IdCard.isValid("44030519750312901X"), "demo patient");
        assertEquals(LocalDate.of(1949, 12, 31), IdCard.birthDate("11010519491231002X"));
        assertEquals("2", IdCard.genderCode("11010519491231002X"));
        assertEquals("1", IdCard.genderCode("110105199003073234"));
    }

    @Test
    void masking() {
        assertEquals("110***********002X", Masking.idNo("11010519491231002X"));
        assertEquals("138****8000", Masking.phone("13800138000"));
        assertEquals("**", Masking.phone("12"));
        assertNull(Masking.idNo(null));
    }

    @Test
    void pinyinInitials() {
        assertEquals("NK", Pinyin.initials("内科"));
        assertEquals("CSHZ", Pinyin.initials("测试患者"));
        assertEquals("ICU1", Pinyin.initials("ICU1"));
    }

    @Test
    void phoneValidation() {
        assertTrue(PhoneNo.isValid("13800138000"));
        assertTrue(PhoneNo.isValid("138 0013 8000"));
        assertTrue(PhoneNo.isValid("+86 138-0013-8000"));
        assertEquals("13800138000", PhoneNo.normalize("+86 138-0013-8000"));
        assertEquals("13800138000", PhoneNo.normalize("8613800138000"));
        assertTrue(PhoneNo.isValid("0755-26881234"), "landline with area code");
        assertTrue(PhoneNo.isValid("010-12345678"));
        assertTrue(PhoneNo.isValid("+852 9123 4567"), "Hong Kong");
        assertFalse(PhoneNo.isValid("12800138000"), "second digit 2");
        assertFalse(PhoneNo.isValid("1380013800"), "10 digits");
        assertFalse(PhoneNo.isValid("138001380001"), "12 digits starting with 1");
        assertFalse(PhoneNo.isValid("26881234"), "landline without area code");
        assertFalse(PhoneNo.isValid("abc"));
    }
}
