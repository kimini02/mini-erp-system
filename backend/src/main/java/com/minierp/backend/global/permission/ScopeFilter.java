package com.minierp.backend.global.permission;

import java.util.*;

public record ScopeFilter(DataScope scope, long userId, List<Long> departmentIds) {
    public String predicate(String alias, Map<String, Object> parameters) {
        if (scope == DataScope.ALL) {
            // 전체 범위는 운영 사원만 뜻한다. 시연 공간의 사원은 운영 목록에 섞이지 않는다.
            return alias + ".demo_session_id IS NULL";
        }
        if (scope == DataScope.SELF) {
            parameters.put("scopeUser", userId);
            return alias + ".id=:scopeUser";
        }
        parameters.put("scopeDepartments", departmentIds);
        return departmentIds.isEmpty() ? "1=0" : alias + ".department_id IN (:scopeDepartments)";
    }

    public boolean includesDepartment(long id) {
        return scope == DataScope.ALL || departmentIds.contains(id);
    }
}
