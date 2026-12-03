package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.attendance.dto.AttendanceMyMonthResponseDto;
import com.minierp.backend.domain.attendance.service.AttendanceService;
import com.minierp.backend.global.permission.Action;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 내 오늘 근태와 이번 달 요약. 화면 GET /api/v1/attendance/today, /me 와 같은 서비스를 부른다. */
@AssistantEnabled
@Component
@RequiredArgsConstructor
public class GetMyAttendanceTool implements AssistantTool {
    public static final String NAME = "get_my_attendance";
    private static final DateTimeFormatter HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm");
    private final AttendanceService attendance;
    private final Clock clock;

    @Override
    public ToolDefinition definition() {
        ToolPermission view = new ToolPermission("MY_ATTENDANCE", Action.VIEW);
        return new ToolDefinition(NAME,
                "질문한 사람 본인의 오늘 근태(출근·퇴근 시각, 지각·조퇴 판정, 휴가 여부)와 이번 달 요약"
                        + "(근무일 workDays, 출근 present, 지각 late, 조퇴 early, 결근 absent, 퇴근 기록 누락 missing, 휴가일 leaveDays)을 돌려준다. "
                        + "입력은 없다. 이번 달만 조회할 수 있고, 다른 사람이나 팀의 근태는 조회할 수 없다.",
                Map.of(), List.of(), view, Visibility.SELF,
                List.of(new ScreenApi("GET", "/api/v1/attendance/today"), new ScreenApi("GET", "/api/v1/attendance/me")));
    }

    @Override
    public ToolData run(JsonNode input) {
        var today = attendance.getTodayAttendance();
        var month = attendance.getMyMonthlyAttendance(YearMonth.now(clock).toString());
        AttendanceMyMonthResponseDto.Summary summary = month.summary();
        var data = ToolInputs.map(
                "today", ToolInputs.map("date", today.workDate().toString(), "dayType", today.dayType(),
                        "holidayName", today.holidayName(), "clockIn", time(today.clockInAt()),
                        "clockOut", time(today.clockOutAt()), "inResult", today.inResult(), "outResult", today.outResult(),
                        "leaveType", today.leave() == null ? null : today.leave().type()),
                "month", ToolInputs.map("month", month.month(), "workDays", summary.workDays(), "present", summary.present(),
                        "late", summary.late(), "early", summary.early(), "absent", summary.absent(),
                        "missing", summary.missing(), "leaveDays", summary.leaveDays()));
        return new ToolData(data, 1, List.of(new ToolSource("/attendance", "내 근태")));
    }

    private static String time(LocalDateTime value) {
        return value == null ? null : value.format(HOUR_MINUTE);
    }
}
