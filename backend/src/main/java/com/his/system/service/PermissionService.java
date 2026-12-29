package com.his.system.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.his.system.entity.Permission;
import com.his.system.mapper.PermissionMapper;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Predicate;

@Service
public class PermissionService {
    private final PermissionMapper mapper;
    public PermissionService(PermissionMapper mapper) { this.mapper = mapper; }

    public List<String> codesOfUser(Long userId) { return mapper.selectCodesByUser(userId); }

    public List<Permission> all() {
        return mapper.selectList(new QueryWrapper<Permission>().orderByAsc("sort_no", "code"));
    }

    /** 当前用户的菜单树（只含菜单，不含按钮）。 */
    public List<MenuNode> menuTree(Set<String> granted) {
        return tree(p -> granted.contains(p.getCode()) && "MENU".equals(p.getPermType()));
    }

    /** 某类角色可授予的完整权限树（含按钮），用于角色授权界面。 */
    public List<MenuNode> grantableTree(String grantKind) {
        return tree(p -> grantKind.equals(p.getGrantKind()));
    }

    private List<MenuNode> tree(Predicate<Permission> filter) {
        Map<String, MenuNode> nodes = new LinkedHashMap<>();
        List<Permission> list = all().stream().filter(filter).toList();
        list.forEach(p -> nodes.put(p.getCode(), new MenuNode(p.getCode(), p.getName(), p.getNameEn(),
                p.getPermType(), p.getPath(), p.getIcon(), p.getGrantKind())));
        List<MenuNode> roots = new ArrayList<>();
        for (Permission p : list) {
            MenuNode parent = p.getParentCode() == null ? null : nodes.get(p.getParentCode());
            if (parent != null) parent.children().add(nodes.get(p.getCode()));
            else if (p.getParentCode() == null) roots.add(nodes.get(p.getCode()));
        }
        return roots;
    }
}
