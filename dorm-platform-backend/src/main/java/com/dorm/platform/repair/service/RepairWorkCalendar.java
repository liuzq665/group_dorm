package com.dorm.platform.repair.service;

import com.dorm.platform.common.SqlStore;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
public class RepairWorkCalendar {
    public static final class Snapshot {
        private final Map<LocalDate, String> exceptions;
        private final Map<String, List<WorkPeriod>> periods;

        private Snapshot(Map<LocalDate, String> exceptions, Map<String, List<WorkPeriod>> periods) {
            this.exceptions = exceptions;
            this.periods = periods;
        }
    }

    private record WorkPeriod(LocalTime start, LocalTime end) {}

    public record Schedule(String date, String hours, List<String> week, List<String> exceptions) {}

    public Schedule schedule(long ruleId) {
        Snapshot calendar = snapshot(ruleId);
        LocalDate today = LocalDate.now();
        Map<String, String> labels = Map.of("DAILY", "日常", "WEEKEND", "周末", "HOLIDAY", "节假日");
        List<String> week = List.of("DAILY", "WEEKEND", "HOLIDAY").stream()
                .map(type -> labels.get(type) + "　" + hours(calendar.periods.getOrDefault(type, List.of())))
                .toList();
        List<String> exceptions = calendar.exceptions.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getKey() + "　按" + labels.getOrDefault(entry.getValue(), "特殊日期") + "时段")
                .toList();
        return new Schedule(today.toString(), hours(periods(calendar, today)), week, exceptions);
    }

    private static String hours(List<WorkPeriod> periods) {
        if (periods.isEmpty()) return "全天暂停计时";
        return String.join("、", periods.stream().map(p -> p.start() + "–" + p.end()).toList());
    }

    private final SqlStore db;

    public RepairWorkCalendar(SqlStore db) {
        this.db = db;
    }

    public Snapshot snapshot(long ruleId) {
        Map<LocalDate, String> exceptions = new HashMap<>();
        for (var row : db.rows("SELECT calendar_date,day_type FROM repair_calendar_exception_rule WHERE rule_id=?", ruleId)) {
            Object value = row.get("calendar_date");
            LocalDate date = value instanceof LocalDate localDate ? localDate : LocalDate.parse(String.valueOf(value));
            exceptions.put(date, String.valueOf(row.get("day_type")));
        }

        Map<String, List<WorkPeriod>> periods = new HashMap<>();
        for (var row : db.rows("SELECT day_type,start_time,end_time FROM repair_rule_work_period WHERE rule_id=? AND enabled=1 ORDER BY day_type,start_time,segment_code", ruleId)) {
            String dayType = String.valueOf(row.get("day_type"));
            WorkPeriod period = new WorkPeriod(LocalTime.parse(String.valueOf(row.get("start_time"))), LocalTime.parse(String.valueOf(row.get("end_time"))));
            periods.computeIfAbsent(dayType, ignored -> new ArrayList<>()).add(period);
        }
        periods.replaceAll((dayType, dayPeriods) -> List.copyOf(dayPeriods));
        return new Snapshot(Map.copyOf(exceptions), Map.copyOf(periods));
    }

    public LocalDateTime addMinutes(long ruleId, LocalDateTime start, long minutes, boolean continuous) {
        if (minutes <= 0 || continuous) return minutes <= 0 ? start : start.plusMinutes(minutes);
        return addMinutes(snapshot(ruleId), start, minutes, continuous);
    }

    public LocalDateTime addMinutes(Snapshot snapshot, LocalDateTime start, long minutes, boolean continuous) {
        if (minutes <= 0) return start;
        if (continuous) return start.plusMinutes(minutes);

        LocalDateTime cursor = start;
        long remaining = minutes;
        for (int days = 0; days < 3650; days++) {
            LocalDate date = cursor.toLocalDate();
            for (var period : periods(snapshot, date)) {
                LocalDateTime periodStart = date.atTime(period.start());
                LocalDateTime periodEnd = date.atTime(period.end());
                if (!cursor.isBefore(periodEnd)) continue;
                LocalDateTime from = cursor.isAfter(periodStart) ? cursor : periodStart;
                long available = ChronoUnit.MINUTES.between(from, periodEnd);
                if (available <= 0) continue;
                if (remaining <= available) return from.plusMinutes(remaining);
                remaining -= available;
            }
            cursor = date.plusDays(1).atStartOfDay();
        }
        throw new IllegalStateException("无法在十年范围内计算维修工作时限");
    }

    public long elapsedMinutes(long ruleId, LocalDateTime start, LocalDateTime end, boolean continuous) {
        if (!end.isAfter(start)) return 0;
        if (continuous) return ChronoUnit.MINUTES.between(start, end);
        return elapsedMinutes(snapshot(ruleId), start, end, continuous);
    }

    public long elapsedMinutes(Snapshot snapshot, LocalDateTime start, LocalDateTime end, boolean continuous) {
        if (!end.isAfter(start)) return 0;
        if (continuous) return ChronoUnit.MINUTES.between(start, end);

        long elapsed = 0;
        for (LocalDate date = start.toLocalDate(); !date.isAfter(end.toLocalDate()); date = date.plusDays(1)) {
            for (var period : periods(snapshot, date)) {
                LocalDateTime periodStart = date.atTime(period.start());
                LocalDateTime periodEnd = date.atTime(period.end());
                LocalDateTime from = start.isAfter(periodStart) ? start : periodStart;
                LocalDateTime to = end.isBefore(periodEnd) ? end : periodEnd;
                if (to.isAfter(from)) elapsed += ChronoUnit.MINUTES.between(from, to);
            }
        }
        return elapsed;
    }

    public long minutesBetween(long ruleId, LocalDateTime start, LocalDateTime end, boolean continuous) {
        if (!end.isAfter(start)) return 0;
        if (continuous) return ChronoUnit.MINUTES.between(start, end);
        return minutesBetween(snapshot(ruleId), start, end, continuous);
    }

    public long minutesBetween(Snapshot snapshot, LocalDateTime start, LocalDateTime end, boolean continuous) {
        if (!end.isAfter(start)) return 0;
        if (continuous) return ChronoUnit.MINUTES.between(start, end);
        return elapsedMinutes(snapshot, start, end, false);
    }

    private List<WorkPeriod> periods(Snapshot snapshot, LocalDate date) {
        String dayType = snapshot.exceptions.get(date);
        if (dayType == null) {
            dayType = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY
                    ? "WEEKEND" : "DAILY";
        }
        return snapshot.periods.getOrDefault(dayType, List.of());
    }
}
