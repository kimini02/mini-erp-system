package com.minierp.backend.experiment;

import com.minierp.backend.domain.approval.service.ApprovalLineResolver;
import com.minierp.backend.domain.approval.service.ApprovalLineResolver.Resolved;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SplittableRandom;

import static com.minierp.backend.global.persistence.SqlStore.number;
import static org.assertj.core.api.Assertions.assertThat;

final class InboxExperimentData {
    static final long CHIEF = 1;
    static final long LEADER = 2;
    static final long HR = 3;
    static final long EMPLOYEE = 4;
    private static final int BATCH = 1000;
    private static final List<String> GENERAL_TITLES = List.of(
            "노트북 구매 요청", "사무용품 구매", "출장 비용 품의", "소프트웨어 갱신", "교육비 지원", "회의실 장비 교체");

    private final JdbcTemplate jdbc;
    private final ApprovalLineResolver resolver;
    private final int teams;
    private final int teamSize;
    private final long seed;
    private final LocalDateTime reference;

    InboxExperimentData(
            JdbcTemplate jdbc, ApprovalLineResolver resolver, int teams, int teamSize,
            long seed, LocalDateTime reference) {
        this.jdbc = jdbc;
        this.resolver = resolver;
        this.teams = teams;
        this.teamSize = teamSize;
        this.seed = seed;
        this.reference = reference;
    }

    record Dataset(int employees, int documents, long lines, List<Map<String, Object>> states,
                   List<Map<String, Object>> linesByApprover) {
    }

    private record Person(long id, long department, int position, int role) {
    }

    private record Form(long id, String prefix, String code, double employeeRate, double chiefRate) {
    }

    private record Draft(LocalDateTime submitted, Person person, Form form, String title, String status, long draw) {
    }

    private record Sequence(String prefix, int year) {
    }

    Dataset load(int years) {
        List<Person> people = organization();
        configureHrReference();
        List<Form> forms = List.of(form("LEAVE", .8, .3), form("OVERTIME", .6, 0), form("GENERAL", .4, .2));
        List<Draft> drafts = drafts(people, forms, years);
        Map<Sequence, Long> sequences = new HashMap<>();
        Map<Long, Map<Form, List<Resolved>>> snapshots = new HashMap<>();
        List<Object[]> documents = new ArrayList<>();
        List<Object[]> lines = new ArrayList<>();
        long lineCount = 0;
        for (Draft draft : drafts) {
            long id = 1L + documents.size();
            var byForm = snapshots.computeIfAbsent(draft.person().id(), ignored -> new HashMap<>());
            List<Resolved> steps = byForm.computeIfAbsent(draft.form(), ignored -> resolve(draft));
            List<Resolved> active = steps.stream()
                    .filter(step -> step.kind().equals("APPROVER") && step.skipReason() == null)
                    .toList();
            String status = active.isEmpty() ? "APPROVED" : draft.status();
            int actionOrder = active.isEmpty() ? 0
                    : active.get((int) Math.floorMod(draft.draw(), (long) active.size())).order();
            Integer currentStep = status.equals("IN_PROGRESS") ? actionOrder : null;
            LocalDateTime completed = status.equals("IN_PROGRESS") ? null : draft.submitted();
            long transitions = 1L + switch (status) {
                case "APPROVED" -> active.size();
                case "WITHDRAWN" -> 1;
                case "REJECTED" -> active.stream().filter(step -> step.order() <= actionOrder).count();
                default -> active.stream().filter(step -> step.order() < actionOrder).count();
            };
            var sequence = new Sequence(draft.form().prefix(), draft.submitted().getYear());
            long sequenceNo = sequences.merge(sequence, 1L, Long::sum);
            String docNo = String.format(Locale.ROOT, "%s-%d-%04d", sequence.prefix(), sequence.year(), sequenceNo);
            documents.add(new Object[] {id, docNo, draft.form().id(), draft.person().id(), draft.person().department(),
                    draft.title(), status, currentStep, draft.submitted(), completed, draft.submitted(),
                    draft.submitted(), transitions});
            for (Resolved step : steps) {
                if (step.person() == null || (step.kind().equals("REFERENCE") && step.skipReason() != null)) {
                    continue;
                }
                String lineStatus = lineStatus(step, status, actionOrder, active);
                boolean acted = "APPROVED".equals(lineStatus) || "REJECTED".equals(lineStatus);
                var person = step.person();
                lines.add(new Object[] {++lineCount, id, step.order(), step.kind(), person.get("id"),
                        person.get("name"), person.get("title"), person.get("department"), step.source(), step.rule(),
                        lineStatus, step.skipReason(), acted ? draft.submitted() : null,
                        "REJECTED".equals(lineStatus) ? "합성 반려 사유" : null});
            }
        }
        batch("""
                INSERT INTO approval_documents(id,doc_no,form_id,drafter_id,drafter_dept_id,title,status,current_step,
                  submitted_at,completed_at,created_at,updated_at,version)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, documents);
        batch("""
                INSERT INTO approval_lines(id,document_id,step_order,line_kind,approver_id,approver_name,approver_title,
                  approver_dept,source,rule_label,status,skip_reason,acted_at,comment)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, lines);
        sequences.forEach((key, count) -> jdbc.update(
                "INSERT INTO doc_no_sequences(prefix,doc_year,last_seq) VALUES (?,?,?)",
                key.prefix(), key.year(), count));
        return verify(people.size(), documents.size(), lineCount);
    }

    private List<Person> organization() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isZero();
        jdbc.update("DELETE FROM departments WHERE id<>1");
        jdbc.update("UPDATE departments SET name='워크플로 회사' WHERE id=1");
        List<Person> people = new ArrayList<>();
        people.add(new Person(CHIEF, 1, 5, 1));
        List<Object[]> departments = new ArrayList<>();
        for (int team = 0; team < teams; team++) {
            long department = team + 2L;
            departments.add(new Object[] {department, "실험팀 " + (team + 1), "BENCH-" + department, team + 1});
            for (int member = 0; member < teamSize; member++) {
                int position = member == 0 ? 4 : member <= teamSize / 2 ? 1 : member % 2 == 0 ? 2 : 3;
                people.add(new Person(people.size() + 1L, department, position, member == 0 ? 2 : 3));
            }
        }
        batch("INSERT INTO departments(id,name,code,sort_order,parent_id,active) VALUES (?,?,?,?,1,1)", departments);
        LocalDateTime hired = reference.minusYears(10);
        List<Object[]> users = people.stream().map(person -> new Object[] {
                person.id(), hired, "실험사원 " + person.id(), "employee-" + person.id() + "@example.invalid",
                "bench-" + person.id(), person.department(), person.position(), hired.toLocalDate()}).toList();
        batch("""
                INSERT INTO users(id,created_at,user_name,user_email,login_id,department_id,position_id,hire_date,status)
                VALUES (?,?,?,?,?,?,?,?,'ACTIVE')
                """, users);
        batch("INSERT INTO user_roles(user_id,role_id) VALUES (?,?)",
                people.stream().map(person -> new Object[] {person.id(), person.role()}).toList());
        batch("UPDATE departments SET head_user_id=? WHERE id=?", people.stream()
                .filter(person -> person.role() != 3)
                .map(person -> new Object[] {person.id(), person.department()})
                .toList());
        return people;
    }

    private void configureHrReference() {
        // A clean installation may not have the optional HR role or the V3 conditional reference step.
        jdbc.update("INSERT INTO roles(code,name,is_system) VALUES ('BENCH_HR','실험 인사 담당',0)");
        long role = jdbc.queryForObject("SELECT id FROM roles WHERE code='BENCH_HR'", Long.class);
        jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES (?,?)", HR, role);
        long leaveForm = number(resolver.getForm("LEAVE"), "id");
        int updated = jdbc.update("""
                UPDATE approval_form_steps SET role_id=?
                WHERE form_id=? AND step_order=3 AND line_kind='REFERENCE' AND approver_type='ROLE'
                """, role, leaveForm);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO approval_form_steps(form_id,step_order,line_kind,approver_type,role_id)
                    VALUES (?,3,'REFERENCE','ROLE',?)
                    """, leaveForm, role);
        }
    }

    private Form form(String code, double employeeRate, double chiefRate) {
        var row = resolver.getForm(code);
        return new Form(number(row, "id"), (String) row.get("doc_prefix"), code, employeeRate, chiefRate);
    }

    private List<Draft> drafts(List<Person> people, List<Form> forms, int years) {
        LocalDateTime start = reference.minusYears(years);
        LocalDateTime recent = reference.minusDays(14);
        List<Draft> drafts = new ArrayList<>();
        for (YearMonth month = YearMonth.from(start); !month.isAfter(YearMonth.from(reference));
                month = month.plusMonths(1)) {
            for (Person person : people) {
                for (Form form : forms) {
                    long monthNumber = month.getYear() * 12L + month.getMonthValue();
                    long drawSeed = (monthNumber * people.size() + person.id() - 1) * forms.size() + form.id();
                    var random = new SplittableRandom(seed ^ Long.rotateLeft(drawSeed * 0x9E3779B97F4A7C15L, 21));
                    double rate = person.id() == CHIEF ? form.chiefRate() : form.employeeRate();
                    if (random.nextDouble() >= rate) {
                        continue;
                    }
                    LocalDateTime submitted = month.atDay(1).atStartOfDay()
                            .plusSeconds(random.nextLong(month.lengthOfMonth() * 86400L));
                    if (submitted.isBefore(start) || !submitted.isBefore(reference)) {
                        continue;
                    }
                    double stateDraw = random.nextDouble();
                    String status = !submitted.isBefore(recent) ? "IN_PROGRESS"
                            : stateDraw < .05 ? "REJECTED" : stateDraw < .07 ? "WITHDRAWN" : "APPROVED";
                    String title = switch (form.code()) {
                        case "LEAVE" -> "휴가 신청";
                        case "OVERTIME" -> "특근 신청";
                        default -> GENERAL_TITLES.get(random.nextInt(GENERAL_TITLES.size()));
                    };
                    drafts.add(new Draft(submitted, person, form, title, status, random.nextLong()));
                }
            }
        }
        drafts.sort(Comparator.comparing(Draft::submitted)
                .thenComparing(draft -> draft.person().id()).thenComparing(draft -> draft.form().id()));
        return drafts;
    }

    private List<Resolved> resolve(Draft draft) {
        Person person = draft.person();
        return resolver.resolveLine(resolver.getForm(draft.form().code()), person.id(), person.department(), null);
    }

    private static String lineStatus(Resolved step, String document, int actionOrder, List<Resolved> active) {
        if (step.kind().equals("REFERENCE")) {
            return null;
        }
        if (step.skipReason() != null) {
            return "SKIPPED";
        }
        return switch (document) {
            case "APPROVED" -> "APPROVED";
            case "WITHDRAWN" -> step.order() == active.get(0).order() ? "PENDING" : "WAITING";
            default -> {
                if (step.order() < actionOrder) {
                    yield "APPROVED";
                }
                if (step.order() > actionOrder) {
                    yield "WAITING";
                }
                yield document.equals("IN_PROGRESS") ? "PENDING" : "REJECTED";
            }
        };
    }

    private Dataset verify(int employees, int documents, long lines) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(employees);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM approval_documents", Long.class)).isEqualTo(documents);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM approval_lines", Long.class)).isEqualTo(lines);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM approval_documents d WHERE d.status='IN_PROGRESS' AND
                  (1<>(SELECT COUNT(*) FROM approval_lines l WHERE l.document_id=d.id AND
                       l.line_kind='APPROVER' AND l.status='PENDING')
                   OR NOT EXISTS (SELECT 1 FROM approval_lines l WHERE l.document_id=d.id AND
                       l.line_kind='APPROVER' AND l.status='PENDING' AND l.step_order=d.current_step))
                """, Long.class)).as("진행 중 문서의 결재 차례").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM approval_lines rejected JOIN approval_lines later
                  ON later.document_id=rejected.document_id AND later.step_order>rejected.step_order
                WHERE rejected.status='REJECTED' AND later.line_kind='APPROVER'
                  AND later.status NOT IN ('WAITING','SKIPPED')
                """, Long.class)).as("반려 뒤의 결재 줄").isZero();
        var states = jdbc.queryForList("""
                SELECT status,COUNT(*) AS documents,ROUND(100.0*COUNT(*)/? ,2) AS percent
                FROM approval_documents GROUP BY status ORDER BY status
                """, documents);
        var distribution = jdbc.queryForList("""
                SELECT approver_id,line_kind,COUNT(*) AS line_count,ROUND(100.0*COUNT(*)/? ,2) AS percent
                FROM approval_lines GROUP BY approver_id,line_kind ORDER BY approver_id,line_kind
                """, lines);
        return new Dataset(employees, documents, lines, states, distribution);
    }

    private void batch(String sql, List<Object[]> rows) {
        for (int start = 0; start < rows.size(); start += BATCH) {
            jdbc.batchUpdate(sql, rows.subList(start, Math.min(start + BATCH, rows.size())));
        }
    }
}
