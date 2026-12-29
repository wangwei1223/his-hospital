package com.his.system.service;

import java.util.ArrayList;
import java.util.List;

public record MenuNode(String code, String name, String nameEn, String type, String path, String icon,
                       String grantKind, List<MenuNode> children) {
    public MenuNode(String code, String name, String nameEn, String type, String path, String icon, String grantKind) {
        this(code, name, nameEn, type, path, icon, grantKind, new ArrayList<>());
    }
}
