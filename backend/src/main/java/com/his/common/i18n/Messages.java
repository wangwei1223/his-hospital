package com.his.common.i18n;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/** 按当前请求语言取文案。 */
@Component
public class Messages {
    private final MessageSource source;
    public Messages(MessageSource source) { this.source = source; }
    public String get(String key, Object... args) {
        return source.getMessage(key, args, key, LocaleContextHolder.getLocale());
    }
    /** 按系统默认语言取文案：用于存入数据库的记录文字，不随请求或后台线程的语言变化。 */
    public String getDefault(String key, Object... args) {
        return source.getMessage(key, args, key, com.his.common.config.WebConfig.DEFAULT_LOCALE);
    }
}
