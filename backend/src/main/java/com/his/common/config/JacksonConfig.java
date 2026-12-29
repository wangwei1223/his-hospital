package com.his.common.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;

@Configuration
public class JacksonConfig {
    /** 雪花 ID 超出 JavaScript 安全整数范围，Long 一律序列化为字符串。 */
    @Bean
    public JsonMapperBuilderCustomizer longAsString() {
        SimpleModule m = new SimpleModule("long-as-string");
        m.addSerializer(Long.class, ToStringSerializer.instance);
        m.addSerializer(Long.TYPE, ToStringSerializer.instance);
        return b -> b.addModule(m);
    }
}
