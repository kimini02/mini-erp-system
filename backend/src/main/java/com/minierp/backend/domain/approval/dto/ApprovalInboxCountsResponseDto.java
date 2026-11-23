package com.minierp.backend.domain.approval.dto;

import java.util.Map;
import static com.minierp.backend.global.persistence.SqlStore.number;

public record ApprovalInboxCountsResponseDto(long todo) {
    public static ApprovalInboxCountsResponseDto from(Map<String, Object> row) {
        return new ApprovalInboxCountsResponseDto(number(row, "todo"));
    }
}
