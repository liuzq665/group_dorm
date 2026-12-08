package com.dorm.platform.repair.service;

import com.dorm.platform.common.*;
import com.dorm.platform.security.*;
import com.dorm.platform.notice.service.NoticeService;
import com.dorm.platform.file.service.FileService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.dorm.platform.common.Input.*;
import static com.dorm.platform.common.BizException.require;

@Service
public class RepairService {
    private final SqlStore db;
    private final DataScope scope;
    private final NoticeService notice;
    private final FileService files;
    private final RepairWorkCalendar workCalendar;
    public RepairService(SqlStore db,DataScope scope,NoticeService notice,FileService files,RepairWorkCalendar workCalendar){this.db=db;this.scope=scope;this.notice=notice;this.files=files;this.workCalendar=workCalendar;}
    public List<Map<String,Object>> list(CurrentUser u){return list(u,Map.of(),false);}
    public List<Map<String,Object>> evaluations(CurrentUser u){role(u,"STUDENT");return db.rows("SELECT e.order_id,o.order_no,o.title,e.score,e.comment,e.created_at FROM repair_evaluation e JOIN repair_order o ON o.order_id=e.order_id WHERE o.student_id=? ORDER BY e.created_at DESC,e.evaluation_id DESC",u.id());}
    private String repairerListFilter(long worker){
        return "(CASE WHEN o.current_status IN ('PENDING_ACCEPT','ACCEPTED','DELAYED','REPAIRED') THEN o.repairer_user_id=" + worker
            + " ELSE EXISTS(SELECT 1 FROM repair_dispatch d WHERE d.order_id=o.order_id AND d.repairer_user_id=" + worker + ") END)";
    }
    public List<Map<String,Object>> dashboardStats(CurrentUser u){
        String filter=switch(u.role()){
            case "STUDENT" -> "o.student_id="+u.id();
            case "REPAIRER" -> repairerListFilter(u.id());
            case "DORM_MANAGER" -> scope.buildingFilter(u,"r.building_id");
            default -> "1=1";
        };
        String manualState="o.current_status='PENDING_MANUAL'";
        return db.rows("SELECT CASE WHEN o.current_status='PENDING_REVIEW' THEN 'PENDING_REVIEW' WHEN o.current_status='PENDING_ASSIGN' THEN 'PENDING_ASSIGN' WHEN "+manualState+" THEN 'PENDING_MANUAL' WHEN o.current_status='PENDING_ACCEPT' THEN 'PENDING_ACCEPT' WHEN o.current_status IN ('ACCEPTED','DELAYED') THEN 'IN_REPAIR' WHEN o.current_status='REPAIRED' THEN 'PENDING_CONFIRM' WHEN o.current_status='CONFIRMED' THEN 'COMPLETED' WHEN o.current_status IN ('ARCHIVED','CLOSED','CANCELLED') THEN 'ARCHIVED' END status,COUNT(*) total FROM v_repair_order_dashboard o LEFT JOIN dorm_room r ON r.room_id=o.room_id WHERE "+filter+" AND o.current_status NOT IN ('DRAFT','PENDING_EDIT') GROUP BY status ORDER BY FIELD(status,'PENDING_REVIEW','PENDING_ASSIGN','PENDING_MANUAL','PENDING_ACCEPT','IN_REPAIR','PENDING_CONFIRM','COMPLETED','ARCHIVED')");
    }
    public Map<String,Object> evaluationStats(CurrentUser u){
        role(u,"ADMIN");
        double currentYear=db.rows("SELECT COALESCE(ROUND(AVG(score),2),0) averageScore FROM repair_evaluation WHERE YEAR(created_at)=YEAR(CURRENT_DATE())").stream().mapToDouble(x->((Number)x.get("averageScore")).doubleValue()).findFirst().orElse(0);
        var monthly=db.rows("WITH RECURSIVE months(month_no) AS (SELECT 1 UNION ALL SELECT month_no+1 FROM months WHERE month_no<12) SELECT m.month_no month,COUNT(e.evaluation_id) total,COALESCE(ROUND(AVG(e.score),2),0) averageScore FROM months m LEFT JOIN repair_evaluation e ON YEAR(e.created_at)=YEAR(CURRENT_DATE()) AND MONTH(e.created_at)=m.month_no GROUP BY m.month_no ORDER BY m.month_no");
        var annual=db.rows("SELECT YEAR(e.created_at) year,COUNT(*) total,ROUND(AVG(e.score),2) averageScore FROM repair_evaluation e GROUP BY YEAR(e.created_at) ORDER BY year");
        var repairers=db.rows("SELECT p.repairer_user_id,p.repairer_name,COUNT(e.evaluation_id) total,ROUND(AVG(e.score),2) averageScore FROM repairer_profile p LEFT JOIN repair_result r ON r.repairer_user_id=p.repairer_user_id AND r.result_id=(SELECT MAX(x.result_id) FROM repair_result x WHERE x.order_id=r.order_id) LEFT JOIN repair_evaluation e ON e.order_id=r.order_id GROUP BY p.repairer_user_id,p.repairer_name HAVING COUNT(e.evaluation_id)>0 ORDER BY averageScore DESC,total DESC,p.repairer_user_id");
        return Map.of("currentYearAverage",currentYear,"monthly",monthly,"annual",annual,"repairers",repairers);
    }
    public Map<String,Object> evaluationAnalysis(CurrentUser u,String period,List<Long> repairerIds){
        role(u,"ADMIN");require(Set.of("year1","year10","all").contains(period),"评价年份范围无效");
        StringBuilder where=new StringBuilder(" WHERE 1=1");List<Object> args=new ArrayList<>();
        if(period.equals("year1"))where.append(" AND YEAR(e.created_at)=YEAR(CURRENT_DATE())");
        else if(period.equals("year10"))where.append(" AND e.created_at>=DATE_SUB(CURRENT_DATE(),INTERVAL 10 YEAR)");
        if(repairerIds!=null&&repairerIds.isEmpty())where.append(" AND 1=0");
        if(repairerIds!=null&&!repairerIds.isEmpty()){
            require(repairerIds.size()<=100&&repairerIds.stream().allMatch(id->id>0),"维修人员筛选无效");
            where.append(" AND rr.repairer_user_id IN (").append(String.join(",",Collections.nCopies(repairerIds.size(),"?"))).append(")");args.addAll(repairerIds);
        }
        var monthly=period.equals("year1")?db.rows("WITH RECURSIVE months(month_no) AS (SELECT 1 UNION ALL SELECT month_no+1 FROM months WHERE month_no<12), filtered_evaluations AS (SELECT e.evaluation_id,e.order_id,e.created_at,e.score FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id)"+where+") SELECT m.month_no month,COUNT(e.evaluation_id) total,COALESCE(ROUND(AVG(e.score),2),0) averageScore FROM months m LEFT JOIN filtered_evaluations e ON YEAR(e.created_at)=YEAR(CURRENT_DATE()) AND MONTH(e.created_at)=m.month_no GROUP BY m.month_no ORDER BY m.month_no",args.toArray()):List.<Map<String,Object>>of();
        var annual=db.rows("SELECT YEAR(e.created_at) year,COUNT(*) total,ROUND(AVG(e.score),2) averageScore FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id)"+where+" GROUP BY YEAR(e.created_at) ORDER BY year",args.toArray());
        var repairers=db.rows("SELECT p.repairer_user_id,p.repairer_name,COUNT(e.evaluation_id) total,ROUND(AVG(e.score),2) averageScore FROM repairer_profile p JOIN repair_result rr ON rr.repairer_user_id=p.repairer_user_id AND rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=rr.order_id) JOIN repair_evaluation e ON e.order_id=rr.order_id"+where+" GROUP BY p.repairer_user_id,p.repairer_name ORDER BY p.repairer_name",args.toArray());
        double average=period.equals("year1")?monthly.stream().mapToDouble(row->((Number)row.get("averageScore")).doubleValue()*((Number)row.get("total")).longValue()).sum()/Math.max(1,monthly.stream().mapToLong(row->((Number)row.get("total")).longValue()).sum()):annual.stream().mapToDouble(row->((Number)row.get("averageScore")).doubleValue()*((Number)row.get("total")).longValue()).sum()/Math.max(1,annual.stream().mapToLong(row->((Number)row.get("total")).longValue()).sum());
        return Map.of("period",period,"averageScore",Math.round(average*100.0)/100.0,"monthly",monthly,"annual",annual,"repairers",repairers);
    }
    public Map<String,Object> managerEvaluationAnalysis(CurrentUser u,String period){
        role(u,"DORM_MANAGER");require(Set.of("year1","year10","all").contains(period),"评价年份范围无效");
        String filter=scope.buildingFilter(u,"room.building_id");
        String date=period.equals("year1")?" AND YEAR(e.created_at)=YEAR(CURRENT_DATE())":period.equals("year10")?" AND e.created_at>=DATE_SUB(CURRENT_DATE(),INTERVAL 10 YEAR)":"";
        String joins=" FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id) JOIN repair_order o ON o.order_id=e.order_id JOIN dorm_room room ON room.room_id=o.room_id WHERE "+filter+date;
        var annual=db.rows("SELECT YEAR(e.created_at) year,COUNT(*) total,ROUND(AVG(e.score),2) averageScore"+joins+" GROUP BY YEAR(e.created_at) ORDER BY year");
        var monthly=period.equals("year1")?db.rows("WITH RECURSIVE months(month_no) AS (SELECT 1 UNION ALL SELECT month_no+1 FROM months WHERE month_no<12) SELECT m.month_no month,COUNT(e.evaluation_id) total,COALESCE(ROUND(AVG(e.score),2),0) averageScore FROM months m LEFT JOIN repair_evaluation e ON YEAR(e.created_at)=YEAR(CURRENT_DATE()) AND MONTH(e.created_at)=m.month_no LEFT JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id) LEFT JOIN repair_order o ON o.order_id=e.order_id LEFT JOIN dorm_room room ON room.room_id=o.room_id AND "+filter+" WHERE e.evaluation_id IS NULL OR room.building_id IN (SELECT building_id FROM manager_building_scope WHERE manager_user_id="+u.id()+") GROUP BY m.month_no ORDER BY m.month_no"):List.<Map<String,Object>>of();
        var repairers=db.rows("SELECT p.repairer_user_id,p.repairer_name,COUNT(e.evaluation_id) total,ROUND(AVG(e.score),2) averageScore FROM repairer_profile p JOIN repair_result rr ON rr.repairer_user_id=p.repairer_user_id AND rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=rr.order_id) JOIN repair_evaluation e ON e.order_id=rr.order_id JOIN repair_order o ON o.order_id=e.order_id JOIN dorm_room room ON room.room_id=o.room_id WHERE "+filter+date+" GROUP BY p.repairer_user_id,p.repairer_name ORDER BY p.repairer_name");
        double average=period.equals("year1")?monthly.stream().mapToDouble(row->((Number)row.get("averageScore")).doubleValue()*((Number)row.get("total")).longValue()).sum()/Math.max(1,monthly.stream().mapToLong(row->((Number)row.get("total")).longValue()).sum()):annual.stream().mapToDouble(row->((Number)row.get("averageScore")).doubleValue()*((Number)row.get("total")).longValue()).sum()/Math.max(1,annual.stream().mapToLong(row->((Number)row.get("total")).longValue()).sum());
        return Map.of("period",period,"averageScore",Math.round(average*100.0)/100.0,"monthly",monthly,"annual",annual,"repairers",repairers);
    }
    public Map<String,Object> repairerStats(CurrentUser u,String eventYear,String eventMonth,String ratingYear,String ratingMonth){
        role(u,"REPAIRER");int eventY=parseYear(eventYear),eventM=parseMonth(eventMonth),ratingY=parseYear(ratingYear),ratingM=parseMonth(ratingMonth);
        require(eventM==0||eventY>0,"选择工单统计月份时必须同时选择年份");require(ratingM==0||ratingY>0,"选择评价统计月份时必须同时选择年份");
        long rejected=countEvents("SELECT COUNT(*) FROM repair_dispatch d WHERE d.repairer_user_id=? AND d.dispatch_status='REJECTED'","d.decided_at",u.id(),eventY,eventM);
        long acceptTimeout=countEvents("SELECT COUNT(*) FROM repair_dispatch d WHERE d.repairer_user_id=? AND d.dispatch_status='TIMEOUT'","d.decided_at",u.id(),eventY,eventM);
        long repairTimeout=countEvents("SELECT COUNT(*) FROM repair_exception e JOIN repair_dispatch d ON d.dispatch_id=e.dispatch_id WHERE d.repairer_user_id=? AND e.exception_type='REPAIR_TIMEOUT'","e.created_at",u.id(),eventY,eventM);
        long delays=countEvents("SELECT COUNT(*) FROM repair_delay_request x WHERE x.repairer_user_id=?","x.created_at",u.id(),eventY,eventM);
        long reworks=countEvents("SELECT COUNT(DISTINCT x.request_id) FROM repair_rework_request x JOIN repair_dispatch d ON d.order_id=x.order_id WHERE d.repairer_user_id=?","x.created_at",u.id(),eventY,eventM);
        String ratingWhere=" WHERE rr.repairer_user_id=?"+dateClause("e.created_at",ratingY,ratingM);List<Object> ratingArgs=dateValues(u.id(),ratingY,ratingM);
        var summary=db.one("SELECT COUNT(*) evaluationCount,COALESCE(ROUND(AVG(e.score),2),0) averageScore FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id)"+ratingWhere,ratingArgs.toArray());
        List<Map<String,Object>> trend;
        if(ratingY==0)trend=db.rows("SELECT YEAR(e.created_at) year,CAST(YEAR(e.created_at) AS CHAR) label,COUNT(*) evaluationCount,ROUND(AVG(e.score),2) averageScore FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id) WHERE rr.repairer_user_id=? GROUP BY YEAR(e.created_at),CAST(YEAR(e.created_at) AS CHAR) ORDER BY YEAR(e.created_at)",u.id());
        else if(ratingM==0)trend=db.rows("WITH RECURSIVE months(month_no) AS (SELECT 1 UNION ALL SELECT month_no+1 FROM months WHERE month_no<12), worker_evaluations AS (SELECT e.created_at,e.score FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id) WHERE rr.repairer_user_id=? AND YEAR(e.created_at)=?) SELECT m.month_no month,CONCAT(m.month_no,'月') label,COUNT(e.created_at) evaluationCount,COALESCE(ROUND(AVG(e.score),2),0) averageScore FROM months m LEFT JOIN worker_evaluations e ON MONTH(e.created_at)=m.month_no GROUP BY m.month_no ORDER BY m.month_no",u.id(),ratingY);
        else trend=db.rows("SELECT YEAR(e.created_at) year,MONTH(e.created_at) month,CONCAT(MONTH(e.created_at),'月') label,COUNT(*) evaluationCount,ROUND(AVG(e.score),2) averageScore FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id)"+ratingWhere+" GROUP BY YEAR(e.created_at),MONTH(e.created_at) ORDER BY year,month",ratingArgs.toArray());
        var years=db.rows("SELECT year FROM (SELECT YEAR(d.created_at) year FROM repair_dispatch d WHERE d.repairer_user_id=? UNION SELECT YEAR(e.created_at) FROM repair_exception e JOIN repair_dispatch d ON d.dispatch_id=e.dispatch_id WHERE d.repairer_user_id=? UNION SELECT YEAR(x.created_at) FROM repair_delay_request x WHERE x.repairer_user_id=? UNION SELECT YEAR(x.created_at) FROM repair_rework_request x JOIN repair_dispatch d ON d.order_id=x.order_id WHERE d.repairer_user_id=? UNION SELECT YEAR(e.created_at) FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id) WHERE rr.repairer_user_id=?) years ORDER BY year DESC",u.id(),u.id(),u.id(),u.id(),u.id());
        var rejectedRows=db.rows("SELECT o.order_id,o.order_no,o.title,d.decision_reason,d.decided_at FROM repair_dispatch d JOIN repair_order o ON o.order_id=d.order_id WHERE d.repairer_user_id=? AND d.dispatch_status='REJECTED' ORDER BY d.decided_at DESC",u.id());
        var acceptTimeoutRows=db.rows("SELECT o.order_id,o.order_no,o.title,d.accept_deadline,d.decided_at FROM repair_dispatch d JOIN repair_order o ON o.order_id=d.order_id WHERE d.repairer_user_id=? AND d.dispatch_status='TIMEOUT' ORDER BY d.decided_at DESC",u.id());
        var repairTimeoutRows=db.rows("SELECT DISTINCT o.order_id,o.order_no,o.title,e.reason,e.created_at FROM repair_exception e JOIN repair_dispatch d ON d.dispatch_id=e.dispatch_id JOIN repair_order o ON o.order_id=e.order_id WHERE d.repairer_user_id=? AND e.exception_type='REPAIR_TIMEOUT' ORDER BY e.created_at DESC",u.id());
        var delayRows=db.rows("SELECT o.order_id,o.order_no,o.title,x.reason,x.expected_finish_at,x.current_status,x.review_reason,x.created_at FROM repair_delay_request x JOIN repair_order o ON o.order_id=x.order_id WHERE x.repairer_user_id=? ORDER BY x.created_at DESC",u.id());
        var reworkRows=db.rows("SELECT DISTINCT o.order_id,o.order_no,o.title,o.current_status,x.created_at,x.request_status FROM repair_rework_request x JOIN repair_order o ON o.order_id=x.order_id JOIN repair_dispatch d ON d.order_id=o.order_id WHERE d.repairer_user_id=? ORDER BY x.created_at DESC",u.id());
        var workload=db.one("""
            SELECT COUNT(CASE WHEN current_status='PENDING_ACCEPT' THEN 1 END) pending_accept,
                   COUNT(CASE WHEN current_status='ACCEPTED' THEN 1 END) in_repair,
                   COUNT(CASE WHEN current_status='DELAYED' THEN 1 END) delayed_count,
                   COUNT(CASE WHEN current_status='REPAIRED' THEN 1 END) pending_confirm
              FROM v_repair_order_dashboard WHERE repairer_user_id=?
            """,u.id());
        long pendingAccept=id(workload.get("pending_accept")),inRepair=id(workload.get("in_repair"));
        long delayedOrders=id(workload.get("delayed_count")),pendingConfirm=id(workload.get("pending_confirm"));
        long current=pendingAccept+inRepair+delayedOrders+pendingConfirm;
        long total=db.count("SELECT COUNT(DISTINCT o.order_id) FROM repair_order o JOIN repair_dispatch d ON d.order_id=o.order_id WHERE d.repairer_user_id=? AND o.current_status IN ('CONFIRMED','ARCHIVED','CLOSED','CANCELLED')",u.id());
        long accepted=db.count("SELECT COUNT(*) FROM repair_dispatch WHERE repairer_user_id=? AND dispatch_status='ACCEPTED'",u.id());
        long completed=db.count("SELECT COUNT(DISTINCT rr.order_id) FROM repair_result rr WHERE rr.repairer_user_id=?",u.id());
        Map<String,Object> result=new LinkedHashMap<>();result.put("pendingAccept",pendingAccept);result.put("inRepair",inRepair);result.put("delayedOrders",delayedOrders);result.put("pendingConfirm",pendingConfirm);result.put("current",current);result.put("history",total);result.put("accepted",accepted);result.put("completed",completed);result.put("rejected",rejected);result.put("acceptTimeout",acceptTimeout);result.put("repairTimeout",repairTimeout);result.put("delays",delays);result.put("reworks",reworks);result.put("evaluations",summary.get("evaluationCount"));result.put("averageScore",summary.get("averageScore"));
        result.put("recordCounts",Map.of("rejected",rejected,"acceptTimeout",acceptTimeout,"repairTimeout",repairTimeout,"delays",delays,"reworks",reworks));result.put("ratingSummary",Map.of("evaluationCount",summary.get("evaluationCount"),"averageScore",summary.get("averageScore")));result.put("ratingTrend",trend);result.put("availableYears",years.stream().map(row->row.get("year")).filter(Objects::nonNull).toList());result.put("rejectRecords",rejectedRows);result.put("acceptTimeoutRecords",acceptTimeoutRows);result.put("repairTimeoutRecords",repairTimeoutRows);result.put("delayRecords",delayRows);result.put("reworkRecords",reworkRows);return result;
    }
    private long countEvents(String sql,String timeColumn,long repairer,int year,int month){return db.count(sql+dateClause(timeColumn,year,month),dateValues(repairer,year,month).toArray());}
    private String dateClause(String column,int year,int month){return year==0?"":" AND YEAR("+column+")=?"+(month==0?"":" AND MONTH("+column+")=?");}
    private List<Object> dateValues(long repairer,int year,int month){List<Object> values=new ArrayList<>();values.add(repairer);if(year>0)values.add(year);if(month>0)values.add(month);return values;}
    private int parseYear(String value){if(value==null||value.isBlank())return 0;int n=Integer.parseInt(value);require(n>=2000&&n<=9999,"统计年份无效");return n;}
    private int parseMonth(String value){if(value==null||value.isBlank())return 0;int n=Integer.parseInt(value);require(n>=1&&n<=12,"统计月份无效");return n;}
    public List<Map<String,Object>> monthlyStats(CurrentUser u){
        role(u,"ADMIN","DORM_MANAGER");String buildingFilter=u.role().equals("DORM_MANAGER")?" AND EXISTS(SELECT 1 FROM dorm_room room WHERE room.room_id=o.room_id AND "+scope.buildingFilter(u,"room.building_id")+")":"";
        return db.rows("WITH RECURSIVE months(month_no) AS (SELECT 1 UNION ALL SELECT month_no+1 FROM months WHERE month_no<12) SELECT m.month_no month,COUNT(o.order_id) total FROM months m LEFT JOIN repair_order o ON YEAR(o.created_at)=YEAR(CURRENT_DATE()) AND MONTH(o.created_at)=m.month_no AND o.current_status NOT IN ('DRAFT','CANCELLED')"+buildingFilter+" GROUP BY m.month_no ORDER BY m.month_no");
    }
    public List<Map<String,Object>> list(CurrentUser u,Map<String,String> filters,boolean archived){
        String filter=switch(u.role()){
            case "STUDENT" -> "o.student_id="+u.id();
            case "REPAIRER" -> repairerListFilter(u.id());
            default -> scope.buildingFilter(u,"o.building_id");
        };
        StringBuilder sql=new StringBuilder("SELECT o.*,(SELECT c.confirmed_at FROM repair_confirmation c WHERE c.order_id=o.order_id) confirmed_at,(SELECT MAX(x.reviewed_at) FROM repair_rework_request x WHERE x.order_id=o.order_id AND x.request_status='WITHDRAWN') rework_withdrawn_at,(SELECT MAX(x.created_at) FROM repair_result x WHERE x.order_id=o.order_id) completed_at,(SELECT MAX(x.submitted_at) FROM repair_submission_version x WHERE x.order_id=o.order_id) latest_submitted_at,(SELECT MAX(x.created_at) FROM repair_rework_request x WHERE x.order_id=o.order_id AND x.request_status='PENDING') rework_started_at,(SELECT x.created_at FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_started_at,(SELECT x.request_id FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_request_id,(SELECT x.result_id FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_result_id,(SELECT x.requested_minutes FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_requested_minutes,(SELECT x.supplement_requested_at FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_supplement_requested_at,(SELECT x.supplement_submitted_at FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_supplement_submitted_at,(SELECT x.expected_finish_at FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_expected_finish_at,(SELECT x.repairer_user_id FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING' ORDER BY x.request_id DESC LIMIT 1) delay_repairer_user_id,(SELECT x.current_status FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.created_at>=COALESCE((SELECT MAX(d.created_at) FROM repair_dispatch d WHERE d.order_id=o.order_id AND d.dispatch_status='ACCEPTED'),o.created_at) ORDER BY x.request_id DESC LIMIT 1) delay_status,(SELECT MAX(x.created_at) FROM repair_audit x WHERE x.order_id=o.order_id AND x.result='RETURNED') last_returned_at,(SELECT d.decided_at FROM repair_dispatch d WHERE d.order_id=o.order_id AND d.dispatch_status='ACCEPTED' ORDER BY d.dispatch_id DESC LIMIT 1) dispatch_accepted_at,(SELECT d.created_at FROM repair_dispatch d WHERE d.dispatch_id=o.dispatch_id) invited_at,(SELECT review_minutes FROM repair_rule WHERE rule_id=o.rule_id) review_minutes,(SELECT near_minutes FROM repair_rule WHERE rule_id=o.rule_id) near_minutes,(SELECT review_escalation_minutes FROM repair_rule WHERE rule_id=o.rule_id) review_escalation_minutes,(SELECT reminder_repeat_minutes FROM repair_rule WHERE rule_id=o.rule_id) reminder_repeat_minutes,(SELECT manual_reminder_minutes FROM repair_rule WHERE rule_id=o.rule_id) manual_reminder_minutes,(SELECT capacity_wait_minutes FROM repair_rule WHERE rule_id=o.rule_id) capacity_wait_minutes,(SELECT accept_minutes FROM repair_rule WHERE rule_id=o.rule_id) accept_minutes,(SELECT normal_minutes FROM repair_rule WHERE rule_id=o.rule_id) normal_minutes,(SELECT urgent_minutes FROM repair_rule WHERE rule_id=o.rule_id) urgent_minutes,(SELECT confirm_days FROM repair_rule WHERE rule_id=o.rule_id) confirm_days,(SELECT edit_days FROM repair_rule WHERE rule_id=o.rule_id) edit_days,EXISTS(SELECT 1 FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING') delay_pending,EXISTS(SELECT 1 FROM operation_log l WHERE l.module='repair' AND l.action='auto_dispatch_retry' AND l.business_id=o.order_id) auto_dispatch_retried FROM v_repair_order_dashboard o WHERE ").append(filter);
        sql.append(archived?" AND o.current_status IN ('CONFIRMED','ARCHIVED','CLOSED','CANCELLED')":" AND (o.current_status NOT IN ('CONFIRMED','ARCHIVED','CLOSED','CANCELLED') OR EXISTS(SELECT 1 FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING'))");
        List<Object> args=new ArrayList<>();
        if(!u.role().equals("STUDENT"))sql.append(" AND o.current_status<>'DRAFT'");
        String status=Objects.toString(filters.get("status"),"").trim();boolean overdueOnly="AUDIT_OVERDUE".equals(status);if(!status.isEmpty()){
            if("DELAY_PENDING".equals(status))sql.append(" AND EXISTS(SELECT 1 FROM repair_delay_request x WHERE x.order_id=o.order_id AND x.current_status='PENDING')");
            else if(overdueOnly||"PENDING_MANUAL".equals(status)){}
            else {List<String> statuses=switch(status){case "IN_REPAIR"->List.of("ACCEPTED","DELAYED");case "PENDING_CONFIRM"->List.of("REPAIRED");case "COMPLETED"->List.of("CONFIRMED");case "PENDING_MANUAL"->u.role().equals("REPAIRER")?List.of("PENDING_MANUAL","PENDING_ASSIGN"):List.of("PENDING_MANUAL");default->List.of(status);};sql.append(" AND o.current_status IN (").append(String.join(",",Collections.nCopies(statuses.size(),"?"))).append(")");args.addAll(statuses);}
        }
        for(String[] f:new String[][]{{"orderNo","o.order_no"},{"student","o.student_name"}}){String v=Objects.toString(filters.get(f[0]),"").trim();if(!v.isEmpty()){sql.append(" AND ").append(f[1]).append(" LIKE ?");args.add("%"+v+"%");}}
        for(String[] f:new String[][]{{"repairerName","o.repairer_name"},{"buildingName","o.building_name"},{"roomNo","o.room_no"},{"categoryName","o.category_name"}}){String v=Objects.toString(filters.get(f[0]),"").trim();if(!v.isEmpty()){sql.append(" AND ").append(f[1]).append(" LIKE ?");args.add("%"+v+"%");}}
        for(String[] f:new String[][]{{"orderId","o.order_id"},{"repairer","o.repairer_user_id"},{"building","o.building_id"},{"room","o.room_id"},{"category","o.category_id"}}){String v=Objects.toString(filters.get(f[0]),"").trim();if(!v.isEmpty()){sql.append(" AND ").append(f[1]).append("=?");args.add(id(v));}}
        String from=Objects.toString(filters.get("completedFrom"),"").trim(),to=Objects.toString(filters.get("completedTo"),"").trim();if(!from.isEmpty()){sql.append(" AND EXISTS(SELECT 1 FROM repair_result x WHERE x.order_id=o.order_id AND x.created_at>=?)");args.add(from+" 00:00:00");}if(!to.isEmpty()){sql.append(" AND EXISTS(SELECT 1 FROM repair_result x WHERE x.order_id=o.order_id AND x.created_at<DATE_ADD(?,INTERVAL 1 DAY))");args.add(to);}
        sql.append(" ORDER BY COALESCE(o.assignment_queued_at,o.manual_since,o.updated_at,o.created_at) DESC");
        var rows=db.rows(sql.toString(),args.toArray());
        var roundStats=dispatchRoundStats(rows);
        var dispatchSummaries=u.role().equals("STUDENT")?Map.<Long,Map<String,Object>>of():dispatchCandidateSummaries(rows,roundStats);
        if(!u.role().equals("STUDENT"))restoreSubmittedVersions(rows);
        Map<Long,RepairWorkCalendar.Snapshot> calendars=new HashMap<>();
        for(var row:rows){
            long order=id(row.get("order_id")),ruleId=id(row.get("rule_id"));
            var round=roundStats.get(order);
            row.put("rework",round!=null&&flag(round,"rework"));
            row.put("dispatch_failure_count",round==null?0:id(round.get("dispatch_failure_count")));
            row.put("manual_reason_label",text(row,"manual_reason").isBlank() ? "" : manualReasonText(text(row,"manual_reason")));
            boolean dispatchAttention="PENDING_ASSIGN".equals(row.get("current_status"))&&Set.of("NO_MATCH","NO_CANDIDATE","OVERLOAD","DISPATCH_FAILED").contains(text(row,"manual_reason"));
            boolean repairAttention=Set.of("ACCEPTED","DELAYED").contains(row.get("current_status"))&&!flag(row,"delay_pending")&&row.get("repair_deadline")!=null&&!time(row.get("repair_deadline")).isAfter(LocalDateTime.now());
            populateDeadlines(row,calendars.computeIfAbsent(ruleId,workCalendar::snapshot));
            if("PENDING_ASSIGN".equals(row.get("current_status")))
                row.put("dispatch_priority",dispatchPriority(flag(row,"urgent"),id(row.get("dispatch_failure_count"))>0,flag(row,"assignment_wait_overdue"),flag(row,"rework")));
            boolean reviewAttention=flag(row,"review_overdue")||"DELAY_EXPIRED_UNREVIEWED".equals(text(row,"manual_reason"));
            String manualCategory=reviewAttention?"AUDIT_OVERDUE":repairAttention||"REPAIR_TIMEOUT".equals(text(row,"manual_reason"))?"REPAIR_EXCEPTION":"DISPATCH_COORDINATION";
            row.put("manual_category",manualCategory);
            row.put("manual_category_label",switch(manualCategory){case "AUDIT_OVERDUE"->"审核逾期";case "REPAIR_EXCEPTION"->"维修超时";default->"派单协调";});
            row.put("manual_attention",dispatchAttention||repairAttention||reviewAttention||"PENDING_MANUAL".equals(row.get("current_status")));
            if(!u.role().equals("STUDENT")){
                row.put("display_repairer_name","PENDING_REVIEW".equals(row.get("current_status"))?null:row.get("repairer_name"));
                var summary=dispatchSummaries.get(order);
                row.put("dispatch_candidate_count",summary==null?0:summary.get("candidate_count"));
                row.put("dispatch_available",summary==null?null:summary.get("available"));
                row.put("dispatch_availability",summary==null?null:summary.get("availability"));
            }
            if(u.role().equals("REPAIRER")){row.remove("score");row.remove("comment");}
        }
        if("PENDING_MANUAL".equals(status))rows=rows.stream().filter(row->flag(row,"manual_attention")).toList();
        if(overdueOnly)rows=rows.stream().filter(row->flag(row,"review_overdue")).toList();
        return rows;
    }

    private Map<Long,Map<String,Object>> dispatchRoundStats(List<Map<String,Object>> rows){
        if(rows.isEmpty())return Map.of();
        String orderIds=rows.stream().map(row->Long.toString(id(row.get("order_id")))).distinct().collect(java.util.stream.Collectors.joining(","));
        var stats=db.rows("""
            WITH rounds AS (
                SELECT o.order_id,
                       EXISTS(SELECT 1 FROM repair_rework_request rw WHERE rw.order_id=o.order_id AND rw.request_status IN ('PENDING','APPROVED')) rework,
                       COALESCE(
                           CASE WHEN EXISTS(SELECT 1 FROM repair_rework_request rw WHERE rw.order_id=o.order_id AND rw.request_status IN ('PENDING','APPROVED'))
                                THEN (SELECT MAX(rw.reviewed_at) FROM repair_rework_request rw WHERE rw.order_id=o.order_id AND rw.request_status='APPROVED') END,
                           (SELECT MAX(v.submitted_at) FROM repair_submission_version v WHERE v.order_id=o.order_id AND v.submitted_at IS NOT NULL),
                           o.created_at
                       ) round_started_at
                  FROM repair_order o
                 WHERE o.order_id IN (%s)
            )
            SELECT r.order_id,r.rework,r.round_started_at,
                   COALESCE(SUM(CASE WHEN d.dispatch_status IN ('REJECTED','TIMEOUT') THEN 1 ELSE 0 END),0) dispatch_failure_count
              FROM rounds r
              LEFT JOIN repair_dispatch d ON d.order_id=r.order_id AND d.created_at>=r.round_started_at AND d.dispatch_status NOT IN ('REWORKED','RECALLED')
             GROUP BY r.order_id,r.rework,r.round_started_at
            """.formatted(orderIds));
        Map<Long,Map<String,Object>> result=new HashMap<>();
        for(var row:stats)result.put(id(row.get("order_id")),row);
        return result;
    }

    private Map<Long,Map<String,Object>> dispatchCandidateSummaries(List<Map<String,Object>> rows,Map<Long,Map<String,Object>> roundStats){
        List<Map<String,Object>> queued=rows.stream().filter(row->Set.of("PENDING_MANUAL","PENDING_ASSIGN").contains(text(row,"current_status"))).toList();
        if(queued.isEmpty())return Map.of();
        String orderIds=queued.stream().map(row->Long.toString(id(row.get("order_id")))).distinct().collect(java.util.stream.Collectors.joining(","));
        var workers=db.rows("""
            SELECT p.repairer_user_id,p.max_active_orders,w.work_type_id,s.building_id,COALESCE(loads.active_orders,0) active_orders
              FROM repairer_profile p
              JOIN repairer_work_type w ON w.repairer_user_id=p.repairer_user_id
              JOIN repairer_building_scope s ON s.repairer_user_id=p.repairer_user_id
              LEFT JOIN (
                  SELECT o.repairer_user_id,COUNT(*) active_orders
                    FROM v_repair_order_dashboard o
                   WHERE o.current_status IN ('PENDING_ACCEPT','ACCEPTED','DELAYED')
                   GROUP BY o.repairer_user_id
              ) loads ON loads.repairer_user_id=p.repairer_user_id
             WHERE p.on_duty=1 AND p.enabled=1
            """);
        Map<Long,Map<String,Object>> result=new HashMap<>();
        for(var order:queued){
            long orderId=id(order.get("order_id")),building=id(order.get("building_id")),workType=id(order.get("work_type_id"));
            int candidates=0;boolean available=false;
            for(var worker:workers){
                if(id(worker.get("building_id"))!=building||id(worker.get("work_type_id"))!=workType)continue;
                candidates++;
                if(worker.get("max_active_orders")==null||id(worker.get("active_orders"))<id(worker.get("max_active_orders")))available=true;
            }
            boolean failedQueue="PENDING_ASSIGN".equals(order.get("current_status"))&&"DISPATCH_FAILED".equals(text(order,"manual_reason"));
            String availability=failedQueue?(available?"本轮人员均未接手，可由系统管理员在协调后重新邀请":"本轮人员均未接手，匹配人员当前均无空闲容量"):candidates==0?"当前楼栋没有符合工种要求的在岗维修人员":available?"有合适的维修人员可以接单":"匹配人员均已达到在办上限";
            result.put(orderId,Map.of("candidate_count",candidates,"available",available,"availability",availability));
        }
        return result;
    }

    private void restoreSubmittedVersions(List<Map<String,Object>> rows){
        List<Map<String,Object>> returned=rows.stream().filter(row->"PENDING_EDIT".equals(row.get("current_status"))).toList();
        if(returned.isEmpty())return;
        String orderIds=returned.stream().map(row->Long.toString(id(row.get("order_id")))).distinct().collect(java.util.stream.Collectors.joining(","));
        var versions=db.rows("""
            WITH ranked AS (
                SELECT v.order_id,v.title,v.description,v.category_id,
                       ROW_NUMBER() OVER(PARTITION BY v.order_id ORDER BY v.version_id DESC) row_num
                  FROM repair_submission_version v
                 WHERE v.order_id IN (%s) AND v.submitted_at IS NOT NULL
            )
            SELECT r.order_id,r.title,r.description,r.category_id,c.category_name,c.work_type_id,w.work_type_name
              FROM ranked r JOIN fault_category c ON c.category_id=r.category_id
              JOIN repair_work_type w ON w.work_type_id=c.work_type_id
             WHERE r.row_num=1
            """.formatted(orderIds));
        Map<Long,Map<String,Object>> byOrder=new HashMap<>();
        for(var version:versions)byOrder.put(id(version.get("order_id")),version);
        for(var row:returned){
            var version=byOrder.get(id(row.get("order_id")));
            if(version==null)continue;
            for(String key:List.of("title","description","category_id","category_name","work_type_id","work_type_name"))row.put(key,version.get(key));
        }
    }

    private void populateDeadlines(Map<String,Object> row,RepairWorkCalendar.Snapshot calendar){
        LocalDateTime now=LocalDateTime.now();int nearMinutes=(int)id(row.get("near_minutes"));int escalationMinutes=(int)id(row.get("review_escalation_minutes"));String status=text(row,"current_status");List<Map<String,Object>> items=new ArrayList<>();LocalDateTime queueStarted=null;
        if("PENDING_REVIEW".equals(status)){
            Object start=row.get("rework_started_at")!=null?row.get("rework_started_at"):row.get("latest_submitted_at");
            if(start!=null){queueStarted=time(start);addDeadline(items,"审核",queueStarted,workCalendar.addMinutes(calendar,queueStarted,id(row.get("review_minutes")),false),nearMinutes,now,false,calendar);}
        }else if("PENDING_EDIT".equals(status)&&row.get("last_returned_at")!=null){
            LocalDateTime start=time(row.get("last_returned_at"));addDeadline(items,"修改",start,start.plusDays(id(row.get("edit_days"))),nearMinutes,now,true,calendar);
        }else if("PENDING_ACCEPT".equals(status)&&row.get("accept_deadline")!=null){
            LocalDateTime due=time(row.get("accept_deadline"));addDeadline(items,"接单",time(row.get("invited_at")),due,nearMinutes,now,false,calendar);
        }else if("REPAIRED".equals(status)&&row.get("completed_at")!=null){
            LocalDateTime start=time(row.get("completed_at"));
            if(row.get("rework_withdrawn_at")!=null && time(row.get("rework_withdrawn_at")).isAfter(start))start=time(row.get("rework_withdrawn_at"));
            addDeadline(items,"学生确认",start,start.plusDays(id(row.get("confirm_days"))),nearMinutes,now,true,calendar);
        }else if(Set.of("ACCEPTED","DELAYED","PENDING_MANUAL").contains(status)){
            if(row.get("repair_deadline")!=null){LocalDateTime due=time(row.get("repair_deadline"));LocalDateTime start=row.get("dispatch_accepted_at")==null?due.minusMinutes(id(row.get(flag(row,"urgent")?"urgent_minutes":"normal_minutes"))):time(row.get("dispatch_accepted_at"));addDeadline(items,"维修",start,due,nearMinutes,now,false,calendar);}
        }
            boolean supplementWaiting=flag(row,"delay_pending")&&row.get("delay_supplement_requested_at")!=null&&row.get("delay_supplement_submitted_at")==null;
            row.put("delay_supplement_pending",supplementWaiting);
            if(flag(row,"delay_pending")&&row.get("delay_started_at")!=null&&!supplementWaiting){
                queueStarted=time(row.get("delay_started_at"));LocalDateTime reviewDue=workCalendar.addMinutes(calendar,queueStarted,id(row.get("review_minutes")),false);
                if(row.get("delay_supplement_requested_at")!=null&&row.get("delay_supplement_submitted_at")!=null){long paused=workCalendar.minutesBetween(calendar,time(row.get("delay_supplement_requested_at")),time(row.get("delay_supplement_submitted_at")),false);reviewDue=workCalendar.addMinutes(calendar,reviewDue,paused,false);}
                addDeadline(items,"延期申请审核",queueStarted,reviewDue,nearMinutes,now,false,calendar);
            }
        row.put("deadline_items",items);Map<String,Object> primary=items.stream().min(Comparator.comparingInt(item->deadlineRank(String.valueOf(item.get("time_status"))))).orElse(null);
        row.put("time_status",primary==null?"NO_DEADLINE":primary.get("time_status"));row.put("deadline_at",primary==null?null:primary.get("deadline_at"));row.put("deadline_type",primary==null?null:primary.get("deadline_type"));
        Map<String,Object> reviewDeadline=items.stream().filter(item->Set.of("审核","延期申请审核").contains(item.get("deadline_type"))).findFirst().orElse(null);
        boolean reviewOverdue=reviewDeadline!=null&&"OVERDUE".equals(reviewDeadline.get("time_status"));
        row.put("review_overdue",reviewOverdue);
        LocalDateTime escalatedAt=reviewDeadline==null?null:workCalendar.addMinutes(calendar,time(reviewDeadline.get("deadline_at")),escalationMinutes,false);
        row.put("review_escalated",reviewOverdue&&escalatedAt!=null&&!now.isBefore(escalatedAt));
        row.put("review_escalation_at",escalatedAt);
        LocalDateTime queueAt="PENDING_MANUAL".equals(status)&&row.get("manual_since")!=null?time(row.get("manual_since")):queueStarted!=null?queueStarted:row.get("assignment_queued_at")!=null?time(row.get("assignment_queued_at")):row.get("manual_since")!=null?time(row.get("manual_since")):row.get("latest_submitted_at")!=null?time(row.get("latest_submitted_at")):null;
        row.put("queue_started_at",queueAt);
        if("PENDING_ASSIGN".equals(status)&&queueAt!=null){
            long waited=workCalendar.elapsedMinutes(calendar,queueAt,now,false);
            long interval=Math.max(1,id(row.get("capacity_wait_minutes")));
            row.put("assignment_wait_minutes",waited);
            row.put("assignment_wait_overdue",waited>=interval);
            row.put("assignment_reminder_at",workCalendar.addMinutes(calendar,queueAt,interval,false));
            row.put("assignment_reminder_offset_minutes",Math.abs(waited-interval));
        }
        if("PENDING_MANUAL".equals(status)&&queueAt!=null){
            long waited=workCalendar.elapsedMinutes(calendar,queueAt,now,false);
            long interval=Math.max(1,id(row.get("manual_reminder_minutes")));
            row.put("manual_wait_minutes",waited);
            row.put("manual_wait_overdue",waited>=interval);
            row.put("manual_reminder_at",workCalendar.addMinutes(calendar,queueAt,interval,false));
            row.put("manual_reminder_offset_minutes",Math.abs(waited-interval));
        }
        boolean sameRepairer=row.get("repairer_user_id")!=null&&row.get("delay_repairer_user_id")!=null&&id(row.get("repairer_user_id"))==id(row.get("delay_repairer_user_id"));
        boolean delayApprovalAllowed=flag(row,"delay_pending")&&!flag(row,"delay_supplement_pending")&&(row.get("delay_result_id")!=null||sameRepairer);
        row.put("delay_approval_allowed",delayApprovalAllowed);
    }
    private void addDeadline(List<Map<String,Object>> items,String type,LocalDateTime start,LocalDateTime deadline,int nearMinutes,LocalDateTime now,boolean continuous,RepairWorkCalendar.Snapshot calendar){
        long remaining=deadline.isAfter(now)?workCalendar.minutesBetween(calendar,now,deadline,continuous):-workCalendar.minutesBetween(calendar,deadline,now,continuous);long elapsed=workCalendar.elapsedMinutes(calendar,start,now,continuous);String state=deadline.isBefore(now)?"OVERDUE":remaining<=nearMinutes?"NEAR":"ON_TIME";
        if(!deadline.isAfter(now))state="OVERDUE";
        Map<String,Object> item=new LinkedHashMap<>();item.put("deadline_type",type);item.put("started_at",start);item.put("deadline_at",deadline);item.put("time_status",state);item.put("elapsed_minutes",Math.max(0,elapsed));item.put("remaining_minutes",Math.max(0,remaining));item.put("overdue_minutes",Math.max(0,-remaining));items.add(item);
    }
    private int deadlineRank(String state){return switch(state){case "OVERDUE"->0;case "NEAR"->1;case "ON_TIME"->2;default->3;};}
    private void restoreSubmittedVersion(Map<String,Object> o){if(!"PENDING_EDIT".equals(o.get("current_status")))return;var versions=db.rows("SELECT title,description,category_id FROM repair_submission_version WHERE order_id=? AND submitted_at IS NOT NULL ORDER BY version_id DESC LIMIT 1",o.get("order_id"));if(versions.isEmpty())return;var v=versions.get(0);o.put("title",v.get("title"));o.put("description",v.get("description"));o.put("category_id",v.get("category_id"));var c=db.one("SELECT c.category_name,c.work_type_id,w.work_type_name FROM fault_category c JOIN repair_work_type w ON w.work_type_id=c.work_type_id WHERE c.category_id=?",v.get("category_id"));o.put("category_name",c.get("category_name"));o.put("work_type_id",c.get("work_type_id"));o.put("work_type_name",c.get("work_type_name"));}
    private Map<String,Object> locked(long order){db.one("SELECT order_id FROM repair_order WHERE order_id=? FOR UPDATE",order);return db.one("SELECT * FROM v_repair_order_dashboard WHERE order_id=?",order);}
    private void access(CurrentUser u,Map<String,Object> o){
        switch(u.role()){case "STUDENT":if(id(o.get("student_id"))!=u.id())throw BizException.forbidden();break;
            case "REPAIRER":if(db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND repairer_user_id=?",o.get("order_id"),u.id())==0)throw BizException.forbidden();break;
            default:scope.building(u,id(o.get("building_id")));}
    }
    public Map<String,Object> detail(CurrentUser u,long order){
        var o=db.one("SELECT * FROM v_repair_order_dashboard WHERE order_id=?",order);access(u,o);if(!u.role().equals("STUDENT"))restoreSubmittedVersion(o);
        boolean archived=Set.of("ARCHIVED","CLOSED","CANCELLED").contains(o.get("current_status"));
        list(u,Map.of("orderId",String.valueOf(order)),archived).stream().findFirst().ifPresent(o::putAll);
        o.put("workSchedule", "DRAFT".equals(o.get("current_status")) ? currentWorkSchedule() : workCalendar.schedule(id(o.get("rule_id"))));
        o.put("dispatches",db.rows("SELECT d.*,p.repairer_name FROM repair_dispatch d JOIN v_repairer_profile p ON p.repairer_user_id=d.repairer_user_id WHERE d.order_id=? ORDER BY d.dispatch_id",order));
        if(Set.of("ADMIN","DORM_MANAGER").contains(u.role()))o.put("coordinationLogs",db.rows("SELECT c.coordination_id,c.note,c.created_at,COALESCE(m.manager_name,a.admin_name,'系统管理员') operator_name FROM repair_coordination_log c LEFT JOIN dorm_manager_profile m ON m.manager_user_id=c.operator_user_id LEFT JOIN system_admin_profile a ON a.admin_user_id=c.operator_user_id WHERE c.order_id=? ORDER BY c.coordination_id DESC",order));
        o.put("emergencyCalls",db.rows("SELECT call_id,received_at,responder,situation,recorded_at FROM repair_emergency_call WHERE order_id=? ORDER BY call_id DESC",order));
        o.put("audits",db.rows("SELECT a.*,u.real_name reviewer_name FROM repair_audit a LEFT JOIN v_user_identity u ON u.user_id=a.reviewer_user_id WHERE a.order_id=? ORDER BY a.audit_id",order));
        o.put("delays",db.rows("""
            SELECT x.*, p.repairer_name, COALESCE(x.original_repair_deadline, CASE WHEN x.current_status='PENDING' THEN
                (SELECT d.repair_deadline FROM repair_dispatch d WHERE d.order_id=x.order_id
                 AND d.repairer_user_id=x.repairer_user_id AND d.repair_deadline IS NOT NULL
                 AND d.created_at<=x.created_at ORDER BY d.dispatch_id DESC LIMIT 1) END) original_deadline
              FROM repair_delay_request x LEFT JOIN repairer_profile p ON p.repairer_user_id=x.repairer_user_id
             WHERE x.order_id=? ORDER BY x.request_id
            """,order));
        o.put("delayFiles",db.rows("SELECT x.request_id,f.file_id,f.original_name,f.content_type FROM repair_delay_attachment x JOIN repair_delay_request d ON d.request_id=x.request_id JOIN file_resource f ON f.file_id=x.file_id WHERE d.order_id=?",order));
        o.put("exceptions",db.rows("SELECT * FROM repair_exception WHERE order_id=? ORDER BY exception_id",order));
        var attachments=db.rows("""
            SELECT f.file_id,f.original_name,f.content_type,f.size_bytes,a.purpose,
                   rw.request_id,rr.result_id
            FROM repair_attachment a JOIN file_resource f ON f.file_id=a.file_id
            LEFT JOIN (repair_rework_photo wp JOIN repair_rework_request rw ON rw.request_id=wp.request_id)
                ON a.purpose='REWORK' AND wp.file_id=a.file_id AND rw.order_id=a.order_id
            LEFT JOIN (repair_result_photo rp JOIN repair_result rr ON rr.result_id=rp.result_id)
                ON a.purpose='RESULT' AND rp.file_id=a.file_id AND rr.order_id=a.order_id
            WHERE a.order_id=? ORDER BY a.file_id,rw.request_id,rr.result_id
            """,order);
        o.put("files",attachments);
        o.put("versions",db.rows("SELECT * FROM repair_submission_version WHERE order_id=? ORDER BY version_id",order));
        var requests=db.rows("SELECT r.request_id,r.reason,r.request_status,r.review_reason,r.created_at,r.reviewed_at,u.real_name reviewer_name FROM repair_rework_request r LEFT JOIN v_user_identity u ON u.user_id=r.reviewer_user_id WHERE r.order_id=? ORDER BY r.request_id",order);
        for(var request:requests) request.put("photos",attachments.stream()
                .filter(file->"REWORK".equals(file.get("purpose"))&&file.get("request_id")!=null&&id(file.get("request_id"))==id(request.get("request_id"))).toList());
        o.put("reworkRequests",requests);
        var results=db.rows("SELECT rr.result_id,ROW_NUMBER() OVER (ORDER BY rr.result_id) round_no,rr.repairer_user_id,rp.repairer_name,rr.result_text,rr.created_at FROM repair_result rr JOIN repairer_profile rp ON rp.repairer_user_id=rr.repairer_user_id WHERE rr.order_id=? ORDER BY rr.result_id",order);
        for(var result:results) result.put("photos",attachments.stream()
                .filter(file->"RESULT".equals(file.get("purpose"))&&file.get("result_id")!=null&&id(file.get("result_id"))==id(result.get("result_id"))).toList());
        o.put("resultHistory",results);
        Map<Long,String> resultLabels=new HashMap<>(),requestLabels=new HashMap<>();
        for(int i=0;i<results.size();i++) resultLabels.put(id(results.get(i).get("result_id")),i==0?"首次完工现场":"第 "+i+" 次重修完工现场");
        for(int i=0;i<requests.size();i++) requestLabels.put(id(requests.get(i).get("request_id")),"第 "+(i+1)+" 次重申问题现场");
        for(var file:attachments){
            String group=switch(text(file,"purpose")){
                case "FAULT" -> "首次报修问题现场";
                case "REWORK" -> requestLabels.getOrDefault(file.get("request_id")==null?null:id(file.get("request_id")),"历史重申照片（申请未标注）");
                case "RESULT" -> resultLabels.getOrDefault(file.get("result_id")==null?null:id(file.get("result_id")),"历史完工照片（轮次未标注）");
                case "DELAY" -> "延期申请附件";
                default -> "其他附件";
            };
            file.put("groupLabel",group);
        }
        o.put("rounds",RepairHistory.build(o));
        if(u.role().equals("REPAIRER")){o.remove("score");o.remove("comment");}
        return o;
    }
    public RepairWorkCalendar.Schedule currentWorkSchedule() {
        var current = db.one("SELECT rule_id FROM repair_rule ORDER BY rule_id DESC LIMIT 1");
        return workCalendar.schedule(id(current.get("rule_id")));
    }

    public Map<String,Object> catalog(CurrentUser u){String statusFilter=u.role().equals("STUDENT")?"":" WHERE current_status<>'DRAFT'";var current=db.one("SELECT rule_id,duty_phone FROM repair_rule ORDER BY rule_id DESC LIMIT 1");return Map.of("workSchedule",workCalendar.schedule(id(current.get("rule_id"))),"dutyPhone",Objects.toString(current.get("duty_phone"),""),"workTypes",db.rows("SELECT work_type_id id,work_type_name name FROM repair_work_type WHERE enabled=1"),"categories",db.rows("SELECT category_id id,category_name name,work_type_id workTypeId FROM fault_category WHERE enabled=1"),"repairers",db.rows("SELECT repairer_user_id id,repairer_name name FROM repairer_profile WHERE enabled=1 ORDER BY repairer_name"),"rooms",db.rows("SELECT room_id id,building_id,room_no name FROM dorm_room ORDER BY building_id,floor_no,room_no"),"statuses",db.rows("SELECT DISTINCT current_status status FROM repair_order"+statusFilter+" ORDER BY current_status"));}
    public List<Map<String,Object>> repairersByBuilding(CurrentUser u,String buildingName){
        role(u,"ADMIN","DORM_MANAGER");
        StringBuilder sql=new StringBuilder("SELECT p.repairer_user_id,p.repairer_name,p.employee_no,p.phone,p.on_duty,p.max_active_orders,b.building_id,b.building_name,(SELECT COUNT(*) FROM v_repair_order_dashboard o WHERE o.repairer_user_id=p.repairer_user_id AND o.current_status IN ('PENDING_ACCEPT','ACCEPTED','DELAYED')) active_orders,GROUP_CONCAT(DISTINCT wt.work_type_name ORDER BY wt.work_type_name SEPARATOR '、') work_types FROM v_repairer_profile p JOIN repairer_building_scope s ON s.repairer_user_id=p.repairer_user_id JOIN building b ON b.building_id=s.building_id LEFT JOIN repairer_work_type rw ON rw.repairer_user_id=p.repairer_user_id LEFT JOIN repair_work_type wt ON wt.work_type_id=rw.work_type_id WHERE p.enabled=1 AND ").append(scope.buildingFilter(u,"b.building_id"));
        List<Object> args=new ArrayList<>();String name=Objects.toString(buildingName,"").trim();if(!name.isEmpty()){sql.append(" AND b.building_name LIKE ?");args.add("%"+name+"%");}
        sql.append(" GROUP BY p.repairer_user_id,p.repairer_name,p.employee_no,p.phone,p.on_duty,p.max_active_orders,b.building_id,b.building_name ORDER BY b.building_name,p.repairer_name");
        return db.rows(sql.toString(),args.toArray());
    }
    private void state(Map<String,Object> o,String... allowed){require(Arrays.asList(allowed).contains(o.get("current_status")),"当前工单状态不允许此操作");}
    private boolean isRework(long order){return db.count("SELECT COUNT(*) FROM repair_rework_request WHERE order_id=? AND request_status IN ('PENDING','APPROVED')",order)>0;}
    private boolean isPendingRework(long order){return db.count("SELECT COUNT(*) FROM repair_rework_request WHERE order_id=? AND request_status='PENDING'",order)>0;}
    private Map<String,Object> rule(Map<String,Object> o){return db.one("SELECT * FROM repair_rule WHERE rule_id=?",o.get("rule_id"));}
    private long currentRuleId(){return id(db.one("SELECT rule_id FROM repair_rule ORDER BY rule_id DESC LIMIT 1 FOR UPDATE").get("rule_id"));}
    private void studentNotice(Map<String,Object> o,String message){notice.send(List.of(id(o.get("student_id"))),"报修进度",o.get("order_no")+"："+message);}
    private void content(Map<String,Object>b){required(b,"title");required(b,"description");require(text(b,"title").length()<=120,"标题最多120字");require(db.count("SELECT COUNT(*) FROM fault_category c JOIN repair_work_type w ON w.work_type_id=c.work_type_id WHERE c.category_id=? AND c.enabled=1 AND w.enabled=1",id(b.get("categoryId")))==1,"故障分类无效");}
    private String nextOrderNo(){
        db.one("SELECT rule_id FROM repair_rule ORDER BY rule_id DESC LIMIT 1 FOR UPDATE");
        String date=LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
        int next=((Number)db.one("SELECT COALESCE(MAX(CAST(RIGHT(order_no,4) AS UNSIGNED)),0)+1 next_no FROM repair_order WHERE order_no LIKE CONCAT('WX',?,'%')",date).get("next_no")).intValue();
        require(next<=9999,"当天工单号已达到最大序号");
        return "WX"+date+String.format(Locale.ROOT,"%04d",next);
    }
    @Transactional public Map<String,Object> create(CurrentUser u,Map<String,Object>b){
        role(u,"STUDENT");content(b);var home=scope.accommodation(u.id());require(home!=null&&home.get("room_id")!=null,"你尚未分配宿舍，无法报修，请联系宿管或管理员分配床位");
        long rule=db.count("SELECT MAX(rule_id) FROM repair_rule");
        String no=nextOrderNo();
        long order=db.insert("INSERT INTO repair_order(order_no,student_id,room_id,category_id,title,description,current_status,urgent,rule_id) VALUES(?,?,?,?,?,?,'DRAFT',?,?)",no,u.id(),home.get("room_id"),id(b.get("categoryId")),text(b,"title"),text(b,"description"),flag(b,"urgent"),rule);
        files.attach(u,order,"FAULT",b.get("fileIds"),false);db.log(u.id(),"repair","create",order);return Map.of("orderId",order,"orderNo",no);
    }
    @Transactional public void edit(CurrentUser u,long order,Map<String,Object>b){role(u,"STUDENT");var o=locked(order);access(u,o);state(o,"DRAFT","PENDING_EDIT","CANCELLED");content(b);editDeadline(o);if("CANCELLED".equals(o.get("current_status")))db.update("UPDATE repair_order SET current_status='DRAFT',archived_at=NULL,archive_reason=NULL WHERE order_id=?",order);db.update("UPDATE repair_order SET title=?,description=?,category_id=?,urgent=? WHERE order_id=?",text(b,"title"),text(b,"description"),id(b.get("categoryId")),b.containsKey("urgent")?flag(b,"urgent"):flag(o,"urgent"),order);if(b.containsKey("fileIds"))db.update("DELETE FROM repair_attachment WHERE order_id=? AND purpose='FAULT'",order);files.attach(u,order,"FAULT",b.get("fileIds"),false);}
    private void editDeadline(Map<String,Object> o){if("PENDING_EDIT".equals(o.get("current_status"))){var last=db.one("SELECT created_at FROM repair_audit WHERE order_id=? AND result='RETURNED' ORDER BY audit_id DESC LIMIT 1",o.get("order_id"));require(LocalDateTime.now().isBefore(time(last.get("created_at")).plusDays(id(rule(o).get("edit_days")))),"已超过修改期限");}}
    private void version(long order){db.update("INSERT INTO repair_submission_version(order_id,title,description,category_id) SELECT order_id,title,description,category_id FROM repair_order WHERE order_id=?",order);}
    @Transactional public void submit(CurrentUser u,long order){role(u,"STUDENT");var o=locked(order);access(u,o);state(o,"DRAFT","PENDING_EDIT");editDeadline(o);long ruleId=currentRuleId();version(order);db.update("UPDATE repair_order SET rule_id=?,current_status='PENDING_REVIEW',reject_reason=NULL WHERE order_id=?",ruleId,order);notice.managers(id(o.get("building_id")),"报修待审核",o.get("order_no").toString());db.log(u.id(),"repair","submit",order);}
    @Transactional public void cancel(CurrentUser u,long order){role(u,"STUDENT");var o=locked(order);access(u,o);state(o,"DRAFT","PENDING_EDIT","PENDING_REVIEW","PENDING_ASSIGN","PENDING_MANUAL");require(!isPendingRework(order),"重申审核中请使用“撤回并修改”");require(db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=?",order)==0,"已派单工单不可撤销");db.update("UPDATE repair_order SET current_status='CANCELLED',archived_at=NOW(),archive_reason='STUDENT_CANCELLED' WHERE order_id=?",order);db.log(u.id(),"repair","cancel",order);}
    @Transactional public void resubmit(CurrentUser u,long order){role(u,"STUDENT");var o=locked(order);access(u,o);state(o,"CANCELLED");long ruleId=currentRuleId();version(order);db.update("UPDATE repair_order SET rule_id=?,current_status='PENDING_REVIEW',archived_at=NULL,archive_reason=NULL,reject_reason=NULL WHERE order_id=?",ruleId,order);notice.managers(id(o.get("building_id")),"报修待审核",o.get("order_no").toString());db.log(u.id(),"repair","resubmit",order);}
    public void lockDispatchQueue(){
        // All invitation paths take the same lock before reading queue state or capacity.
        db.one("SELECT rule_id FROM repair_rule ORDER BY rule_id LIMIT 1 FOR UPDATE");
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public void review(CurrentUser u,long order,Map<String,Object>b){
        lockDispatchQueue();
        role(u,"DORM_MANAGER","ADMIN");var o=locked(order);boolean admin=u.role().equals("ADMIN");
        if(admin){state(o,"PENDING_REVIEW");require(isReviewEscalated(order,o,false),"该审核事项尚未升级到系统管理员");}
        else{scope.building(u,id(o.get("building_id")));}
        state(o,"PENDING_REVIEW");boolean pass=flag(b,"pass");
        String reason=pass?text(b,"reason"):required(b,"reason");boolean rework=isPendingRework(order);
        LocalDateTime started=reviewStartedAt(order,o,rework);
        if(b.get("requestId")!=null)require(db.count("SELECT COUNT(*) FROM repair_rework_request WHERE order_id=? AND request_id=? AND request_status='PENDING'",order,id(b.get("requestId")))==1,"重申材料已变更，请重新打开审核");
        if(rework)db.update("UPDATE repair_rework_request SET request_status=?,reviewer_user_id=?,review_reason=?,reviewed_at=NOW() WHERE order_id=? AND request_status='PENDING'",pass?"APPROVED":"REJECTED",u.id(),reason,order);
        boolean urgent=b.containsKey("urgent")?flag(b,"urgent"):flag(o,"urgent");
        Long selectedWorker=pass&&(urgent||rework)&&b.get("repairerUserId")!=null&&!text(b,"repairerUserId").isBlank()?id(b.get("repairerUserId")):null;
        if(selectedWorker!=null){
            db.one("SELECT repairer_user_id FROM repairer_profile WHERE repairer_user_id=? FOR UPDATE",selectedWorker);
            require(eligible(o).stream().anyMatch(candidate->id(candidate.get("repairer_user_id"))==selectedWorker&&hasCapacity(candidate)),"所选维修人员已不可用，请刷新后重新选择");
        }
        if(pass&&rework)db.update("UPDATE repair_dispatch SET dispatch_status='REWORKED' WHERE order_id=? AND dispatch_status='ACCEPTED'",order);
        if(pass&&!rework){
            db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',urgent=?,reject_reason=NULL,manual_reason=NULL,manual_since=NULL,assignment_queued_at=NOW() WHERE order_id=?",urgent,order);
        }else if(pass){
            db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',urgent=?,reject_reason=NULL,manual_reason=NULL,manual_since=NULL,assignment_queued_at=NOW() WHERE order_id=?",urgent,order);
        }else{
            db.update("UPDATE repair_order SET current_status=?,urgent=?,reject_reason=?,manual_reason=NULL,manual_since=NULL,assignment_queued_at=NULL WHERE order_id=?",rework?"REPAIRED":"PENDING_EDIT",urgent,reason,order);
        }
        long auditId=db.insert("INSERT INTO repair_audit(order_id,reviewer_user_id,result,reason) VALUES(?,?,?,?)",order,u.id(),pass?"APPROVED":"RETURNED",reason);
        studentNotice(o,pass?(rework?"重申审核通过，正在安排维修人员":"审核通过"):(rework?"重申未通过："+reason:"请修改："+reason));
        if(selectedWorker!=null)assign(o,selectedWorker,true);
        else if(pass)processPendingAssignments(order);
        db.log(u.id(),"repair",rework?"rework_review":"review",order);
    }
    private boolean hasCapacity(Map<String,Object> worker){return worker.get("max_active_orders")==null||id(worker.get("active_orders"))<id(worker.get("max_active_orders"));}
    private void reserveDispatchCapacity(long worker){
        var profile=db.one("SELECT on_duty,enabled,max_active_orders FROM repairer_profile WHERE repairer_user_id=? FOR UPDATE",worker);
        require(flag(profile,"on_duty")&&flag(profile,"enabled"),"所选维修人员当前不在岗或已停用");
        long active=db.count("SELECT COUNT(DISTINCT order_id) FROM v_repair_order_dashboard WHERE repairer_user_id=? AND current_status IN ('PENDING_ACCEPT','ACCEPTED','DELAYED')",worker);
        Object max=profile.get("max_active_orders");
        require(max==null||active<id(max),"所选维修人员已达到在办上限，请等待系统自动重新匹配");
    }
    private List<Map<String,Object>> manualCandidates(long order,Map<String,Object>o){
        boolean rework=isPendingRework(order)||"REWORK".equals(text(o,"manual_reason"));
        var previous=rework?db.rows("SELECT repairer_user_id FROM repair_result WHERE order_id=? ORDER BY result_id DESC LIMIT 1",order):List.<Map<String,Object>>of();
        long original=previous.isEmpty()?0:id(previous.get(0).get("repairer_user_id"));
        return eligible(o).stream()
            .sorted(Comparator.comparingInt(worker->id(worker.get("repairer_user_id"))==original?0:1)).toList();
    }
    public List<Map<String,Object>> candidates(CurrentUser u,long order){
        role(u,"DORM_MANAGER","ADMIN");
        var o=db.one("SELECT * FROM v_repair_order_dashboard WHERE order_id=?",order);
        scope.building(u,id(o.get("building_id")));
        boolean handover=Set.of("ACCEPTED","DELAYED").contains(o.get("current_status"));
        boolean crossBuilding="ADMIN".equals(u.role())&&(handover||"PENDING_ASSIGN".equals(o.get("current_status")));
        var pool=crossBuilding?eligible(o,true):manualCandidates(order,o);
        return candidateStats(pool.stream().filter(this::hasCapacity)
                .filter(person->!handover||id(person.get("repairer_user_id"))!=id(o.get("repairer_user_id")))
                .toList());
    }
    /** 手动派单选人参考：在候选资格结果上补充维修中/待确认/延期工单数与历史评分。统计口径与维修端 repairerStats 一致，仅本接口计算，不影响自动派单与列表可用性判断。 */
    private List<Map<String,Object>> candidateStats(List<Map<String,Object>> rows){
        if(rows.isEmpty())return rows;
        StringBuilder ids=new StringBuilder();
        for(var row:rows){if(ids.length()>0)ids.append(',');ids.append(id(row.get("repairer_user_id")));}
        var workloads=db.rows("SELECT o.repairer_user_id,COUNT(DISTINCT CASE WHEN o.current_status='ACCEPTED' THEN o.order_id END) in_repair_orders,COUNT(DISTINCT CASE WHEN o.current_status='REPAIRED' THEN o.order_id END) pending_confirm_orders,COUNT(DISTINCT CASE WHEN o.current_status='DELAYED' THEN o.order_id END) delayed_orders FROM v_repair_order_dashboard o WHERE o.repairer_user_id IN ("+ids+") GROUP BY o.repairer_user_id");
        var ratings=db.rows("SELECT rr.repairer_user_id,COUNT(*) evaluation_count,ROUND(AVG(e.score),2) average_score FROM repair_evaluation e JOIN repair_result rr ON rr.result_id=(SELECT MAX(r.result_id) FROM repair_result r WHERE r.order_id=e.order_id) WHERE rr.repairer_user_id IN ("+ids+") GROUP BY rr.repairer_user_id");
        Map<Long,Map<String,Object>> workloadById=new HashMap<>(),ratingById=new HashMap<>();
        for(var row:workloads)workloadById.put(id(row.get("repairer_user_id")),row);
        for(var row:ratings)ratingById.put(id(row.get("repairer_user_id")),row);
        for(var row:rows){
            long worker=id(row.get("repairer_user_id"));var workload=workloadById.get(worker);var rating=ratingById.get(worker);
            row.put("in_repair_orders",workload==null?0:id(workload.get("in_repair_orders")));
            row.put("pending_confirm_orders",workload==null?0:id(workload.get("pending_confirm_orders")));
            row.put("delayed_orders",workload==null?0:id(workload.get("delayed_orders")));
            row.put("evaluation_count",rating==null?0:id(rating.get("evaluation_count")));
            row.put("average_score",rating==null?null:rating.get("average_score"));
        }
        return rows;
    }
    private List<Map<String,Object>> eligible(Map<String,Object>o){return eligible(o,false);}
    private List<Map<String,Object>> eligible(Map<String,Object>o,boolean crossBuilding){
        return db.rows("""
            SELECT p.repairer_user_id,p.repairer_name real_name,p.max_active_orders,
                   (SELECT COUNT(*) FROM v_repair_order_dashboard o
                     WHERE o.repairer_user_id=p.repairer_user_id AND o.current_status IN ('PENDING_ACCEPT','ACCEPTED','DELAYED')) active_orders
              FROM repairer_profile p
             WHERE p.on_duty=1 AND p.enabled=1
               AND EXISTS(SELECT 1 FROM repairer_work_type q WHERE q.repairer_user_id=p.repairer_user_id AND q.work_type_id=?)
               AND (? OR EXISTS(SELECT 1 FROM repairer_building_scope s WHERE s.repairer_user_id=p.repairer_user_id AND s.building_id=?))
             ORDER BY active_orders,(SELECT MAX(ad.dispatch_id) FROM repair_dispatch ad WHERE ad.repairer_user_id=p.repairer_user_id AND ad.dispatch_mode='AUTO'),p.repairer_user_id
            """,o.get("work_type_id"),crossBuilding,o.get("building_id"));
    }
    private boolean attemptedInCurrentRound(long order,long worker){
        return dispatchAttemptsInCurrentRound(order,worker)>0;
    }
    private long dispatchAttemptsInCurrentRound(long order,long worker){
        LocalDateTime started=assignmentRoundStartedAt(order);
        return db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND repairer_user_id=? AND created_at>=? AND dispatch_status NOT IN ('REWORKED','RECALLED')",order,worker,started);
    }
    private LocalDateTime assignmentRoundStartedAt(long order){
        var o=db.one("SELECT created_at FROM repair_order WHERE order_id=?",order);
        var reworks=db.rows("SELECT MAX(reviewed_at) started_at FROM repair_rework_request WHERE order_id=? AND request_status='APPROVED'",order);
        if(isRework(order)&&!reworks.isEmpty()&&reworks.get(0).get("started_at")!=null)return time(reworks.get(0).get("started_at"));
        var versions=db.rows("SELECT MAX(submitted_at) started_at FROM repair_submission_version WHERE order_id=? AND submitted_at IS NOT NULL",order);
        return !versions.isEmpty()&&versions.get(0).get("started_at")!=null?time(versions.get(0).get("started_at")):time(o.get("created_at"));
    }
    private int dispatchPriority(boolean urgent,boolean failed,boolean overdue,boolean rework){
        if(urgent)return 1;
        if(failed)return 2;
        if(overdue)return 3;
        return rework?4:5;
    }
    private void processPendingAssignments(long immediateOrder){
        var queued=db.rows("SELECT o.order_id,o.urgent,o.rule_id,(SELECT capacity_wait_minutes FROM repair_rule WHERE rule_id=o.rule_id) reminder_repeat_minutes,o.assignment_queued_at,EXISTS(SELECT 1 FROM repair_rework_request rw WHERE rw.order_id=o.order_id AND rw.request_status='APPROVED') rework FROM repair_order o WHERE o.current_status='PENDING_ASSIGN'");
        LocalDateTime now=LocalDateTime.now();
        Map<Long,RepairWorkCalendar.Snapshot> calendars=new HashMap<>();
        for(var item:queued){
            boolean retry=dispatchFailureCount(id(item.get("order_id")))>0;
            long ruleId=id(item.get("rule_id"));
            var calendar=calendars.computeIfAbsent(ruleId,workCalendar::snapshot);
            boolean overdue=item.get("assignment_queued_at")!=null&&workCalendar.elapsedMinutes(calendar,time(item.get("assignment_queued_at")),now,false)>=id(item.get("reminder_repeat_minutes"));
            int priority=dispatchPriority(flag(item,"urgent"),retry,overdue,flag(item,"rework"));
            item.put("priority",priority);
        }
        queued.sort((first,second)->{
            int priority=Long.compare(id(first.get("priority")),id(second.get("priority")));
            if(priority!=0)return priority;
            int waiting=Comparator.nullsLast(Comparator.<LocalDateTime>naturalOrder()).compare(first.get("assignment_queued_at")==null?null:time(first.get("assignment_queued_at")),second.get("assignment_queued_at")==null?null:time(second.get("assignment_queued_at")));
            return waiting!=0?waiting:Long.compare(id(first.get("order_id")),id(second.get("order_id")));
        });
        for(var item:queued){
            long order=id(item.get("order_id"));
            tryDispatch(order,order!=immediateOrder);
        }
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void autoDispatchQueued(){
        lockDispatchQueue();
        processPendingAssignments(0);
    }
    private void tryDispatch(long order,boolean notify){
        var o=locked(order);if(!"PENDING_ASSIGN".equals(o.get("current_status")))return;
        List<Map<String,Object>> qualified=eligible(o);
        if(qualified.isEmpty()){
            db.update("UPDATE repair_order SET manual_reason='NO_MATCH',assignment_queued_at=COALESCE(assignment_queued_at,NOW()),abnormal=1 WHERE order_id=?",order);
            String title="暂无匹配人员",content=o.get("order_no")+"当前没有符合工种、负责楼栋和在岗要求的维修人员。工单继续留在待派单，请核对人员配置或请求系统管理员调配。";
            if(notify)reminderOnce(order,"NO_MATCH",String.valueOf(assignmentRoundStartedAt(order).toEpochSecond(ZoneOffset.UTC)),0,title,content,o,List.of(),true,true);else notifyDispatchAttention(o,title,content);
            return;
        }
        List<Map<String,Object>> untried=qualified.stream().filter(worker->!attemptedInCurrentRound(order,id(worker.get("repairer_user_id")))).toList();
        for(var worker:untried){
            long workerId=id(worker.get("repairer_user_id"));
            db.one("SELECT repairer_user_id FROM repairer_profile WHERE repairer_user_id=? FOR UPDATE",workerId);
            var current=eligible(o).stream().filter(candidate->id(candidate.get("repairer_user_id"))==workerId).findFirst().orElse(null);
            if(current==null||!hasCapacity(current))continue;
            assign(o,workerId,false);return;
        }
        if(untried.isEmpty()){
            db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason='DISPATCH_FAILED',manual_since=NULL,abnormal=1 WHERE order_id=?",order);
            if(notify){
                LocalDateTime roundStarted=assignmentRoundStartedAt(order);
                reminderOnce(order,"DISPATCH_EXHAUSTED",String.valueOf(roundStarted.toEpochSecond(ZoneOffset.UTC)),0,"本轮维修人员均未接手",o.get("order_no")+"本轮符合条件的维修人员均已拒绝或接单超时，工单继续保留在待派单队列。派单失败次数已提高队列优先级，请宿管协调或请求系统管理员调配。",o,List.of(),true,true);
            }else notifyDispatchAttention(o,"本轮维修人员均未接手",o.get("order_no")+"本轮符合条件的维修人员均已拒绝或接单超时，工单继续保留在待派单队列。派单失败次数已提高队列优先级，请宿管协调或请求系统管理员调配。");
            return;
        }
        db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason='OVERLOAD',manual_since=NULL,assignment_queued_at=COALESCE(assignment_queued_at,NOW()) WHERE order_id=?",order);
    }
    private void notifyDispatchAttention(Map<String,Object> o,String title,String content){
        long building=id(o.get("building_id"));
        notice.managers(building,title,content);
        notice.admins(building,title,content);
    }
    private void moveToManual(Map<String,Object> order,String reason,String message){
        long orderId=id(order.get("order_id")),building=id(order.get("building_id"));
        db.update("UPDATE repair_order SET current_status='PENDING_MANUAL',manual_reason=?,manual_since=NOW(),abnormal=1 WHERE order_id=?",reason,orderId);
        notice.managers(building,"工单待人工处理",order.get("order_no")+"："+message);
        notice.admins(building,"工单待人工处理",order.get("order_no")+"："+message);
    }
    private void assign(Map<String,Object>o,long worker,boolean manual){
        reserveDispatchCapacity(worker);
        var r=rule(o);LocalDateTime now=LocalDateTime.now();long order=id(o.get("order_id"));
        LocalDateTime acceptDeadline=workCalendar.addMinutes(id(o.get("rule_id")),now,id(r.get("accept_minutes")),false);
        String expectedStatus=Set.of("ACCEPTED","DELAYED").contains(o.get("current_status"))?text(o,"current_status"):"PENDING_ASSIGN";
        int claimed=db.update("UPDATE repair_order SET current_status='PENDING_ACCEPT',manual_reason=NULL,assignment_queued_at=COALESCE(assignment_queued_at,manual_since,NOW()),manual_since=NULL WHERE order_id=? AND current_status=?",order,expectedStatus);
        require(claimed==1,"这张工单的派单状态已更新，请刷新列表");
        db.update("INSERT INTO repair_dispatch(order_id,repairer_user_id,dispatch_mode,dispatch_status,accept_deadline,repair_deadline) VALUES(?,?,?,'PENDING',?,NULL)",order,worker,manual?"MANUAL":"AUTO",acceptDeadline);
        notice.send(List.of(worker),manual?"人工派单待确认":"新的维修派单",o.get("order_no")+"：请确认是否接单。");
        studentNotice(o,"已指派维修人员，等待对方确认接单");
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public void dispatch(CurrentUser u,long order,Map<String,Object>b){
        role(u,"ADMIN","DORM_MANAGER");
        lockDispatchQueue();
        var o=locked(order);scope.building(u,id(o.get("building_id")));
        boolean handover=Set.of("ACCEPTED","DELAYED").contains(o.get("current_status"));
        if(handover){
            require(o.get("repair_deadline")!=null&&!time(o.get("repair_deadline")).isAfter(LocalDateTime.now()),"维修期限已到后方可交接改派");
            require(id(b.get("repairerUserId"))!=id(o.get("repairer_user_id")),"请选择接替维修的人员");
        }else{
            state(o,"PENDING_ASSIGN");
            if("DORM_MANAGER".equals(u.role()))
                require("DISPATCH_FAILED".equals(text(o,"manual_reason")),"宿管仅可在多次派单失败时人工调配本楼栋维修人员");
        }
        require(db.count("SELECT COUNT(*) FROM repair_delay_request WHERE order_id=? AND current_status='PENDING'",order)==0,"请先处理本轮延期申请");
        long worker=id(b.get("repairerUserId"));
        db.one("SELECT repairer_user_id FROM repairer_profile WHERE repairer_user_id=? FOR UPDATE",worker);
        require(eligible(o,"ADMIN".equals(u.role())).stream().anyMatch(candidate->id(candidate.get("repairer_user_id"))==worker&&hasCapacity(candidate)),"所选维修人员已满单、离岗或工种不匹配");
        if(handover){
            recordRepairTimeout(o,"维修期限已到，已确认交接改派");
            db.update("UPDATE repair_dispatch SET dispatch_status='HANDED_OVER' WHERE dispatch_id=?",o.get("dispatch_id"));
            db.update("INSERT INTO repair_coordination_log(order_id,operator_user_id,note) VALUES(?,?,?)",order,u.id(),"已确认维修交接，原维修人员结束处理。"+required(b,"note"));
            notice.send(List.of(id(o.get("repairer_user_id"))),"维修已交接",o.get("order_no")+"已安排其他人员接手。");
        }
        if(db.count("SELECT COUNT(*) FROM repairer_building_scope WHERE repairer_user_id=? AND building_id=?",worker,o.get("building_id"))==0)db.update("INSERT INTO repair_coordination_log(order_id,operator_user_id,note) VALUES(?,?,?)",order,u.id(),"管理员临时邀请外楼栋维修人员，仅限此单");
        assign(o,worker,true);
        if(handover)processPendingAssignments(0);
        db.log(u.id(),"repair","manual_dispatch",order);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public void retry(CurrentUser u,long order){
        lockDispatchQueue();
        role(u,"ADMIN","DORM_MANAGER");var o=locked(order);access(u,o);state(o,"PENDING_ASSIGN");
        require(Set.of("NO_MATCH","NO_CANDIDATE","OVERLOAD","DISPATCH_FAILED").contains(text(o,"manual_reason")),"该工单当前不需要重新匹配维修人员");
        require(!manualCandidates(order,o).isEmpty(),"当前没有新增的合格维修人员可重新尝试派单");
        db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason=NULL,assignment_queued_at=COALESCE(assignment_queued_at,manual_since,NOW()),manual_since=NULL WHERE order_id=?",order);processPendingAssignments(order);db.log(u.id(),"repair","auto_dispatch_retry",order);
    }
    @Transactional public void emergencyCall(CurrentUser u,long order,Long callId,Map<String,Object>b){
        role(u,"DORM_MANAGER","ADMIN");
        var o=locked(order);scope.building(u,id(o.get("building_id")));
        String situation=required(b,"situation"),responder=required(b,"responder");
        require(situation.length()<=500&&responder.length()<=80,"情况说明最多500字，响应人最多80字");
        LocalDateTime received=time(required(b,"receivedAt").replace('T',' '));
        require(!received.isAfter(LocalDateTime.now()),"来电时间不能晚于现在");
        if(callId!=null){
            require(db.count("SELECT COUNT(*) FROM repair_emergency_call WHERE order_id=? AND call_id=?",order,callId)==1,"该工单中没有这条来电记录");
            db.update("UPDATE repair_emergency_call SET received_at=?,responder=?,situation=? WHERE order_id=? AND call_id=?",received,responder,situation,order,callId);
            return;
        }
        db.insert("INSERT INTO repair_emergency_call(order_id,received_at,received_by,responder,situation) VALUES(?,?,?,?,?)",order,received,u.id(),responder,situation);
        studentNotice(o,"紧急来电已登记，响应人："+responder);
        notice.managers(id(o.get("building_id")),"紧急来电已登记",o.get("order_no")+"："+situation+"，响应人："+responder);
    }
    @Transactional public void authorizeDelayRetry(CurrentUser u,long order){
        role(u,"ADMIN","DORM_MANAGER");var o=locked(order);scope.building(u,id(o.get("building_id")));state(o,"ACCEPTED","DELAYED");
        var previous=db.one("SELECT * FROM repair_delay_request WHERE order_id=? AND dispatch_id=? AND original_repair_deadline=? ORDER BY request_id DESC LIMIT 1",order,o.get("dispatch_id"),o.get("repair_deadline"));
        require("REJECTED".equals(previous.get("current_status")),"当前维修期限没有被驳回的延期申请");
        db.update("UPDATE repair_delay_request SET retry_authorized_by=? WHERE request_id=?",u.id(),previous.get("request_id"));
        notice.send(List.of(id(o.get("repairer_user_id"))),"可以重新申请延期",o.get("order_no")+"已核实情况，请说明新的维修计划。");
    }
    @Transactional public void recordCoordination(CurrentUser u,long order,Map<String,Object>b){
        role(u,"DORM_MANAGER","ADMIN");var o=locked(order);scope.building(u,id(o.get("building_id")));state(o,"PENDING_ASSIGN","PENDING_MANUAL","ACCEPTED","DELAYED");String note=required(b,"note");require(note.length()<=500,"协调情况最多500字");
        db.update("INSERT INTO repair_coordination_log(order_id,operator_user_id,note) VALUES(?,?,?)",order,u.id(),note);db.log(u.id(),"repair","record_coordination",order);
    }
    @Transactional public void requestAdminDispatch(CurrentUser u,long order){
        role(u,"DORM_MANAGER");var o=locked(order);scope.building(u,id(o.get("building_id")));state(o,"PENDING_ASSIGN","PENDING_MANUAL","ACCEPTED","DELAYED");long interval=Math.max(1,id(rule(o).get("reminder_repeat_minutes")));long bucket=LocalDateTime.now().toEpochSecond(ZoneOffset.UTC)/60/interval;String key=order+":ADMIN_DISPATCH_REQUEST:"+bucket;
        String reasonLabel=Set.of("ACCEPTED","DELAYED").contains(o.get("current_status"))?"维修期限已到，需要联系维修人员并协调后续处理":manualReasonText(text(o,"manual_reason"));
        if(db.update("INSERT IGNORE INTO repair_workflow_reminder(reminder_key,order_id,reminder_type) VALUES(?,?,'ADMIN_DISPATCH_REQUEST')",key,order)>0){String reason="宿管请求系统管理员协调。当前情况："+reasonLabel;db.update("INSERT INTO repair_coordination_log(order_id,operator_user_id,note,event_type) VALUES(?,?,?,'ADMIN_REQUEST')",order,u.id(),reason);notice.admins(id(o.get("building_id")),"宿管请求协调维修",o.get("order_no")+"："+reasonLabel+"，请检查可调配的合格维修人员。");}
        db.log(u.id(),"repair","request_admin_dispatch",order);
    }
    @Transactional public void remindManagerReview(CurrentUser u,long order){
        role(u,"ADMIN");var o=locked(order);boolean delay=db.count("SELECT COUNT(*) FROM repair_delay_request WHERE order_id=? AND current_status='PENDING'",order)>0;require("PENDING_REVIEW".equals(o.get("current_status"))||delay,"当前没有待提醒的审核事项");String kind=delay?"DELAY":"REVIEW";long interval=Math.max(1,id(rule(o).get("reminder_repeat_minutes")));long bucket=LocalDateTime.now().toEpochSecond(ZoneOffset.UTC)/60/interval;String key=order+":ADMIN_REMIND_MANAGER:"+kind+":"+bucket;
        if(db.update("INSERT IGNORE INTO repair_workflow_reminder(reminder_key,order_id,reminder_type) VALUES(?,?,'ADMIN_REVIEW_NUDGE')",key,order)>0)notice.managers(id(o.get("building_id")),delay?"请宿管审核延期申请":"请宿管审核报修工单",o.get("order_no")+(delay?"的延期申请":"的报修申请")+"仍待审核，请打开工单完成审核。");db.log(u.id(),"repair","remind_manager_review",order);
    }
    @Transactional public void remindAccept(CurrentUser u,long order){
        role(u,"DORM_MANAGER","ADMIN");var o=locked(order);scope.building(u,id(o.get("building_id")));state(o,"PENDING_ACCEPT");require(o.get("accept_deadline")!=null&&time(o.get("accept_deadline")).isAfter(LocalDateTime.now()),"接单期限已过，工单将重新候派");long dispatch=id(o.get("dispatch_id"));long bucket=LocalDateTime.now().toEpochSecond(ZoneOffset.UTC)/600;String key=order+":MANUAL_ACCEPT_REMINDER:"+dispatch+":"+bucket;
        if(db.update("INSERT IGNORE INTO repair_workflow_reminder(reminder_key,order_id,reminder_type) VALUES(?,?,'ACCEPT_REMINDER')",key,order)>0)notice.send(List.of(id(o.get("repairer_user_id"))),"请确认维修派单",o.get("order_no")+"仍待接单，请在接单截止前确认或填写拒单原因。");
        db.log(u.id(),"repair","remind_accept",order);
    }
    private Map<String,Object> responsible(CurrentUser u,Map<String,Object>o){role(u,"REPAIRER");if(o.get("repairer_user_id")==null||id(o.get("repairer_user_id"))!=u.id())throw BizException.forbidden();return db.one("SELECT * FROM repair_dispatch WHERE dispatch_id=?",o.get("dispatch_id"));}
    @Transactional(isolation=Isolation.READ_COMMITTED) public void decision(CurrentUser u,long order,Map<String,Object>b){
        if(!flag(b,"accept"))lockDispatchQueue();
        var o=locked(order);var d=responsible(u,o);state(o,"PENDING_ACCEPT");require(LocalDateTime.now().isBefore(time(d.get("accept_deadline"))),"接单期限已过");boolean accept=flag(b,"accept");String reason=accept?"":required(b,"reason");
        LocalDateTime repairDeadline=accept?workCalendar.addMinutes(id(o.get("rule_id")),LocalDateTime.now(),id(rule(o).get(flag(o,"urgent")?"urgent_minutes":"normal_minutes")),false):null;
        db.update("UPDATE repair_dispatch SET dispatch_status=?,decision_reason=?,decided_at=NOW(),repair_deadline=? WHERE dispatch_id=?",accept?"ACCEPTED":"REJECTED",reason,repairDeadline,d.get("dispatch_id"));
        if(accept){db.update("UPDATE repair_order SET current_status='ACCEPTED' WHERE order_id=?",order);studentNotice(o,"维修人员已接单");}
        else {
            if("MANUAL".equals(d.get("dispatch_mode"))){
                notice.managers(id(o.get("building_id")),"人工派单未接手",o.get("order_no")+"被拒绝："+reason+"。系统将重新匹配其他合格人员。");
                studentNotice(o,"维修人员暂未接手，系统正在重新安排");
            }
            reroute(o);
            processPendingAssignments(order);
        }
        db.log(u.id(),"repair",accept?"accept":"reject",order);
    }
    private void reroute(Map<String,Object> o){
        long order=id(o.get("order_id"));
        long failures=dispatchFailureCount(order);
        if(failures>=2){LocalDateTime started=assignmentRoundStartedAt(order);reminderOnce(order,"DISPATCH_FAILURE",String.valueOf(started.toEpochSecond(ZoneOffset.UTC)),(failures-2)/2,"工单派单多次未接手",o.get("order_no")+"已有"+failures+"次派单被拒或超时，系统已提高其候派顺序，并继续尝试其他符合条件的维修人员。",o,null,true,true);}
        db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason=NULL,assignment_queued_at=COALESCE(assignment_queued_at,manual_since,NOW()),manual_since=NULL WHERE order_id=?",order);
    }
    private long dispatchFailureCount(long order){LocalDateTime started=assignmentRoundStartedAt(order);return db.count("SELECT COUNT(*) FROM repair_dispatch WHERE order_id=? AND dispatch_status IN ('REJECTED','TIMEOUT') AND created_at>=?",order,started);}
    @Transactional(isolation=Isolation.READ_COMMITTED) public void result(CurrentUser u,long order,Map<String,Object>b){
        lockDispatchQueue();
        var o=locked(order);var d=responsible(u,o);state(o,"ACCEPTED","DELAYED");
        String result=required(b,"result");files.attach(u,order,"RESULT",b.get("fileIds"),true);
        LocalDateTime completedAt=LocalDateTime.now();long resultId=db.insert("INSERT INTO repair_result(order_id,repairer_user_id,result_text,created_at) VALUES(?,?,?,?)",order,u.id(),result,completedAt);
        for (Object file : (List<?>) b.get("fileIds")) {
            db.update("INSERT INTO repair_result_photo(result_id,file_id) VALUES(?,?)",resultId,id(file));
        }
        db.update("UPDATE repair_order SET current_status='REPAIRED' WHERE order_id=?",order);
        int pending=db.update("UPDATE repair_delay_request SET result_id=? WHERE order_id=? AND dispatch_id=? AND current_status='PENDING'",resultId,order,d.get("dispatch_id"));
        if(completedAt.isAfter(time(d.get("repair_deadline")))){
            if(pending==0)recordRepairTimeout(o,"维修结果在截止后提交");
            else notice.managers(id(o.get("building_id")),"维修已完成，请审核延期申请",o.get("order_no")+"已提交维修结果，请审核本轮延期申请以确定完工记录。");
        }else if(pending>0){
            db.update("UPDATE repair_delay_request SET current_status='CANCELLED',review_reason='维修已完成，延期申请不再需要',reviewed_at=? WHERE result_id=? AND current_status='PENDING'",completedAt,resultId);
        }
        studentNotice(o,"维修完成，请确认或申请重修");db.log(u.id(),"repair","result",order);
        processPendingAssignments(0);
    }
    @Transactional public void delay(CurrentUser u,long order,Map<String,Object>b){
        var o=locked(order);var d=responsible(u,o);state(o,"ACCEPTED","DELAYED");
        require(db.count("SELECT COUNT(*) FROM repair_delay_request WHERE order_id=? AND current_status='PENDING'",order)==0,"已有待审核延期申请");
        var previous=db.rows("SELECT current_status,retry_authorized_by FROM repair_delay_request WHERE order_id=? AND dispatch_id=? AND original_repair_deadline=? ORDER BY request_id DESC LIMIT 1",order,d.get("dispatch_id"),d.get("repair_deadline"));
        require(previous.isEmpty()||!"REJECTED".equals(previous.get(0).get("current_status"))||previous.get(0).get("retry_authorized_by")!=null,"同一维修期限的申请已被驳回，有新情况请联系宿管核实后重新申请");
        int requestedMinutes=(int)id(b.get("requestedMinutes"));require(requestedMinutes>0,"请填写预计还需要的维修时间");
        files.attach(u,order,"DELAY",b.get("fileIds"),true);
        long request=db.insert("INSERT INTO repair_delay_request(order_id,repairer_user_id,reason,requested_minutes,expected_finish_at,original_repair_deadline,dispatch_id) VALUES(?,?,?,?,NULL,?,?)",order,u.id(),required(b,"reason"),requestedMinutes,d.get("repair_deadline"),d.get("dispatch_id"));
        for(Object f:(List<?>)b.get("fileIds"))db.update("INSERT INTO repair_delay_attachment(request_id,file_id) VALUES(?,?)",request,id(f));
        db.update("UPDATE repair_order SET current_status='DELAYED' WHERE order_id=?",order);
        notice.managers(id(o.get("building_id")),"有延期申请待审核",o.get("order_no")+"的维修人员申请延长维修时间，请查看原因和预计所需时长。");db.log(u.id(),"repair","delay",order);
    }
    @Transactional public void supplementDelay(CurrentUser u,long order,Map<String,Object>b){
        var o=locked(order);responsible(u,o);state(o,"ACCEPTED","DELAYED");
        var delay=db.one("SELECT * FROM repair_delay_request WHERE order_id=? AND current_status='PENDING' ORDER BY request_id DESC LIMIT 1 FOR UPDATE",order);
        require(delay!=null&&delay.get("supplement_requested_at")!=null&&delay.get("supplement_submitted_at")==null,"当前没有等待补充时长的延期申请");
        int requestedMinutes=(int)id(b.get("requestedMinutes"));require(requestedMinutes>0,"请填写大于0的预计维修分钟数");
        db.update("UPDATE repair_delay_request SET requested_minutes=?,supplement_submitted_at=NOW() WHERE request_id=?",requestedMinutes,delay.get("request_id"));
        notice.managers(id(o.get("building_id")),"延期申请时长已补充",o.get("order_no")+"的维修人员已更新预计所需时长，请继续审核原延期申请。");
        db.log(u.id(),"repair","delay_supplement_submitted",order);
    }
    @Transactional public void reviewDelay(CurrentUser u,long order,Map<String,Object>b){
        role(u,"DORM_MANAGER","ADMIN");var o=locked(order);boolean admin=u.role().equals("ADMIN");
        if(!admin)scope.building(u,id(o.get("building_id")));

        var delay=db.one("SELECT * FROM repair_delay_request WHERE order_id=? AND current_status='PENDING' FOR UPDATE",order);
        if(admin)require(isReviewEscalated(order,o,true),"该延期审核事项尚未升级到系统管理员");
        if(flag(b,"requestUpdate")){
            require(id(delay.get("supplement_count"))==0&&delay.get("supplement_requested_at")==null,"这条申请已经使用过一次修改机会");
            require(delay.get("result_id")==null,"维修结果已提交，不能再要求修改延期时长");
            String updateReason=required(b,"reason");LocalDateTime now=LocalDateTime.now();
            LocalDateTime supplementDeadline=workCalendar.addMinutes(id(o.get("rule_id")),now,id(rule(o).get("manual_reminder_minutes")),false);
            db.update("UPDATE repair_delay_request SET supplement_count=1,supplement_original_minutes=requested_minutes,supplement_requested_at=?,supplement_deadline=?,supplement_reason=?,supplement_reviewer_id=?,review_reason=? WHERE request_id=?",now,supplementDeadline,updateReason,u.id(),updateReason,delay.get("request_id"));
            notice.send(List.of(id(delay.get("repairer_user_id"))),"请调整延期申请时长",o.get("order_no")+"的延期理由可以继续审核，但预计所需时长需要调整。请在"+supplementDeadline+"前提交新的预计时长。");
            studentNotice(o,"宿管要求维修人员补充确认延期时长，审核截止时间不会重新计算");db.log(u.id(),"repair","delay_supplement_requested",order);return;
        }
        boolean pass=flag(b,"pass");String reason=pass?text(b,"reason"):required(b,"reason");
        boolean completed=delay.get("result_id")!=null;
        boolean waiting=delay.get("supplement_requested_at")!=null&&delay.get("supplement_submitted_at")==null;
        require(!pass||!waiting,"维修人员尚未提交调整后的时长");
        var activeRows=db.rows("SELECT * FROM repair_dispatch WHERE order_id=? AND dispatch_id=? AND dispatch_status='ACCEPTED'",order,delay.get("dispatch_id"));
        var activeDispatch=activeRows.isEmpty()?null:activeRows.get(0);
        LocalDateTime approvedDeadline=null;
        if(pass&&!completed){
            require(activeDispatch!=null&&id(activeDispatch.get("repairer_user_id"))==id(delay.get("repairer_user_id")),"当前维修人员已变更，不能批准原维修人员的延期申请");
            int requestedMinutes=(int)id(delay.get("requested_minutes"));require(requestedMinutes>0,"延期申请缺少有效的预计时长，请退回维修人员补充");
            approvedDeadline=workCalendar.addMinutes(id(o.get("rule_id")),LocalDateTime.now(),requestedMinutes,false);
            db.update("UPDATE repair_dispatch SET repair_deadline=? WHERE dispatch_id=?",approvedDeadline,activeDispatch.get("dispatch_id"));
        }
        db.update("UPDATE repair_delay_request SET current_status=?,reviewer_user_id=?,review_reason=?,reviewed_at=NOW(),expected_finish_at=? WHERE request_id=?",pass?"APPROVED":"REJECTED",u.id(),reason,approvedDeadline,delay.get("request_id"));
        if(completed){
            if(pass)db.update("INSERT INTO repair_exception(order_id,dispatch_id,exception_type,reason) VALUES(?,?,'DELAYED_COMPLETION','延期获批，维修已完成')",order,delay.get("dispatch_id"));
            else {
                var round=new HashMap<>(o);
                round.put("dispatch_id",delay.get("dispatch_id"));
                recordRepairTimeout(round,"维修在原截止后完成，延期未获批准");
            }
        }else if(activeDispatch!=null){
            db.update("UPDATE repair_order SET current_status=?,manual_reason=NULL WHERE order_id=?",pass?"DELAYED":"ACCEPTED",order);
            if(!pass&&!LocalDateTime.now().isBefore(time(activeDispatch.get("repair_deadline"))))recordRepairTimeout(o,"延期申请未获批准，维修仍未完成且原维修期限已到");
        }
        String outcome=pass?"延期已批准，获批 "+delay.get("requested_minutes")+" 个工作分钟"+(completed?"，本轮记为延期完成":"，新维修截止为 "+approvedDeadline.toString().replace('T',' ')):"延期申请未通过："+reason;
        notice.send(List.of(id(delay.get("repairer_user_id"))),"延期申请审核结果",o.get("order_no")+"："+outcome);
        studentNotice(o,outcome);
        db.log(u.id(),"repair","delay_review",order);
    }
    @Transactional public void confirm(CurrentUser u,long order){confirm(u,order,Map.of("score",5,"comment","学生确认维修完成"));}
    @Transactional public void confirm(CurrentUser u,long order,Map<String,Object>b){role(u,"STUDENT");var o=locked(order);access(u,o);state(o,"REPAIRED");long score=b.containsKey("score")?id(b.get("score")):5;require(score>=1&&score<=5,"评分必须为1到5分");String comment=Objects.toString(b.get("comment"),"").trim();confirmOrder(o,"STUDENT");db.update("INSERT INTO repair_evaluation(order_id,score,comment) VALUES(?,?,?)",order,score,comment);db.update("UPDATE repair_order SET current_status='ARCHIVED',archived_at=NOW(),archive_reason='EVALUATED' WHERE order_id=?",order);}
    private void defaultEvaluation(long order){db.update("INSERT IGNORE INTO repair_evaluation(order_id,score,comment) VALUES(?,5,'')",order);}
    private void confirmOrder(Map<String,Object>o,String mode){long order=id(o.get("order_id"));db.update("INSERT INTO repair_confirmation(order_id,confirmation_mode) VALUES(?,?)",order,mode);db.update("UPDATE repair_order SET current_status=?,archived_at=?,archive_reason=? WHERE order_id=?",mode.equals("AUTO")?"ARCHIVED":"CONFIRMED",mode.equals("AUTO")?LocalDateTime.now():null,mode.equals("AUTO")?"AUTO_CONFIRMED":null,order);if(mode.equals("AUTO"))defaultEvaluation(order);studentNotice(o,mode.equals("AUTO")?"确认期限已到，系统已按默认五星归档":"已确认维修，可在规定时间内评价");}
    private LocalDateTime reviewStartedAt(long order,Map<String,Object>o,boolean rework){
        if(rework){var rows=db.rows("SELECT created_at FROM repair_rework_request WHERE order_id=? AND request_status='PENDING' ORDER BY request_id DESC LIMIT 1",order);if(!rows.isEmpty())return time(rows.get(0).get("created_at"));}
        var versions=db.rows("SELECT submitted_at FROM repair_submission_version WHERE order_id=? AND submitted_at IS NOT NULL ORDER BY version_id DESC LIMIT 1",order);
        return versions.isEmpty()?time(o.get("created_at")):time(versions.get(0).get("submitted_at"));
    }
    @Transactional public void evaluate(CurrentUser u,long order,Map<String,Object>b){role(u,"STUDENT");var o=locked(order);access(u,o);state(o,"CONFIRMED");long score=id(b.get("score"));require(score>=1&&score<=5,"评分必须为1到5分");String comment=Objects.toString(b.get("comment"),"").trim();db.update("INSERT INTO repair_evaluation(order_id,score,comment) VALUES(?,?,?)",order,score,comment);db.update("UPDATE repair_order SET current_status='ARCHIVED',archived_at=NOW(),archive_reason='EVALUATED' WHERE order_id=?",order);db.log(u.id(),"repair","evaluate",order);}
    @Transactional public Map<String,Object> rework(CurrentUser u,long order,Map<String,Object>b){
        role(u,"STUDENT");
        var o=locked(order);access(u,o);state(o,"REPAIRED");
        require(!isPendingRework(order),"已有待审核重修申请");
        long ruleId=currentRuleId();
        Object max=db.one("SELECT max_rework_count FROM repair_rule WHERE rule_id=?",ruleId).get("max_rework_count");
        long count=db.count("SELECT COUNT(*) FROM repair_rework_request WHERE order_id=? AND request_status='APPROVED'",order);
        require(max==null||count<id(max),"已达到重修次数上限，请新建普通报修");
        long request=db.insert("INSERT INTO repair_rework_request(order_id,requester_user_id,reason) VALUES(?,?,?)",order,u.id(),required(b,"reason"));
        Object selected=b.get("fileIds");
        files.attach(u,order,"REWORK",selected,false);
        if(selected instanceof List<?> ids) for(Object file:ids){
            db.update("INSERT INTO repair_rework_photo(request_id,file_id) VALUES(?,?)",request,id(file));
        }
        db.update("UPDATE repair_order SET rule_id=?,current_status='PENDING_REVIEW' WHERE order_id=?",ruleId,order);
        notice.managers(id(o.get("building_id")),"重修待审核",o.get("order_no").toString());
        db.log(u.id(),"repair","rework",order);
        return Map.of("orderId",order,"requestId",request);
    }

    @Transactional public void withdrawRework(CurrentUser u,long order,long request){
        role(u,"STUDENT");
        var o=locked(order);access(u,o);state(o,"PENDING_REVIEW");
        int changed=db.update("UPDATE repair_rework_request SET request_status='WITHDRAWN',reviewed_at=NOW() WHERE request_id=? AND order_id=? AND requester_user_id=? AND request_status='PENDING'",request,order,u.id());
        require(changed==1,"该重申申请已处理，请刷新工单");
        db.update("UPDATE repair_order SET current_status='REPAIRED' WHERE order_id=?",order);
        db.log(u.id(),"repair","withdraw_rework",order);
    }
    private void repairTimeout(Map<String,Object>o){recordRepairTimeout(o,"超过维修截止时间仍未提交完工结果");}
    private void recordRepairTimeout(Map<String,Object>o,String reason){
        long dispatch=id(o.get("dispatch_id"));
        if(db.count("SELECT COUNT(*) FROM repair_exception WHERE dispatch_id=? AND exception_type='REPAIR_TIMEOUT'",dispatch)>0)return;
        db.update("INSERT INTO repair_exception(order_id,dispatch_id,exception_type,reason) VALUES(?,?,'REPAIR_TIMEOUT',?)",o.get("order_id"),dispatch,reason);
        db.update("UPDATE repair_order SET abnormal=1 WHERE order_id=?",o.get("order_id"));
        notice.managers(id(o.get("building_id")),"维修期限已到",o.get("order_no")+"仍在维修中，原维修人员可以继续提交结果。请宿管联系跟进，必要时协调改派。");
        notice.admins(id(o.get("building_id")),"维修期限已到",o.get("order_no")+"仍未完工，工单保留在维修中，请关注协调进展。");
        if(o.get("repairer_user_id")!=null)notice.send(List.of(id(o.get("repairer_user_id"))),"维修期限已到",o.get("order_no")+"已超过原维修期限，请尽快提交维修结果或联系宿管说明处理计划。");
    }
    private boolean isReviewEscalated(long order,Map<String,Object>o,boolean delay){
        LocalDateTime started;
        long pauseMinutes=0;
        if(delay){var request=db.rows("SELECT created_at,supplement_requested_at,supplement_submitted_at FROM repair_delay_request WHERE order_id=? AND current_status='PENDING' ORDER BY request_id DESC LIMIT 1",order);if(request.isEmpty())return false;var row=request.get(0);if(row.get("supplement_requested_at")!=null&&row.get("supplement_submitted_at")==null)return false;started=time(row.get("created_at"));if(row.get("supplement_requested_at")!=null)pauseMinutes=workCalendar.minutesBetween(id(o.get("rule_id")),time(row.get("supplement_requested_at")),time(row.get("supplement_submitted_at")),false);}
        else started=reviewStartedAt(order,o,isPendingRework(order));
        Map<String,Object>r=rule(o);LocalDateTime deadline=workCalendar.addMinutes(id(r.get("rule_id")),started,id(r.get("review_minutes")),false);if(pauseMinutes>0)deadline=workCalendar.addMinutes(id(r.get("rule_id")),deadline,pauseMinutes,false);LocalDateTime escalatedAt=workCalendar.addMinutes(id(r.get("rule_id")),deadline,id(r.get("review_escalation_minutes")),false);return !LocalDateTime.now().isBefore(escalatedAt);
    }
    private int reminderInterval(Map<String,Object>r){return Math.max(1,(int)id(r.get("reminder_repeat_minutes")));}
    private void reminderOnce(long order,String reminderType,String anchor,long bucket,String title,String content,Map<String,Object>o,Collection<Long>users,boolean managers,boolean admins){
        String key=order+":"+reminderType+":"+anchor+":"+bucket;
        if(db.update("INSERT IGNORE INTO repair_workflow_reminder(reminder_key,order_id,reminder_type) VALUES(?,?,?)",key,order,reminderType)>0){
            if(users!=null&&!users.isEmpty())notice.send(users,title,content);long building=id(o.get("building_id"));if(managers)notice.managers(building,title,content);if(admins)notice.admins(building,title,content);
        }
    }
    private void remindReview(long order,Map<String,Object>o,LocalDateTime started,String kind,String itemId){
        LocalDateTime now=LocalDateTime.now();Map<String,Object>r=rule(o);int limit=(int)id(r.get("review_minutes")),near=(int)id(r.get("near_minutes")),escalation=(int)id(r.get("review_escalation_minutes")),repeat=reminderInterval(r);
        boolean continuous=false;long ruleId=id(r.get("rule_id"));long pauseMinutes=0;
        if(kind.equals("DELAY")){var request=db.one("SELECT supplement_requested_at,supplement_submitted_at FROM repair_delay_request WHERE request_id=?",Long.parseLong(itemId));if(request.get("supplement_requested_at")!=null&&request.get("supplement_submitted_at")==null)return;if(request.get("supplement_requested_at")!=null)pauseMinutes=workCalendar.minutesBetween(ruleId,time(request.get("supplement_requested_at")),time(request.get("supplement_submitted_at")),continuous);}
        LocalDateTime deadline=workCalendar.addMinutes(ruleId,started,limit,continuous),nearAt=workCalendar.addMinutes(ruleId,started,Math.max(0,limit-near),continuous);if(pauseMinutes>0){deadline=workCalendar.addMinutes(ruleId,deadline,pauseMinutes,continuous);nearAt=workCalendar.addMinutes(ruleId,nearAt,pauseMinutes,continuous);}LocalDateTime escalatedAt=workCalendar.addMinutes(ruleId,deadline,escalation,continuous);String anchor=itemId+"-"+started.toEpochSecond(ZoneOffset.UTC);
        String display=kind.equals("DELAY")?"延期申请审核":"报修审核";
        if(!now.isBefore(nearAt)&&now.isBefore(deadline))reminderOnce(order,kind+"_NEAR",anchor,0,"审核即将截止",o.get("order_no")+"的"+display+"将在"+near+"分钟内到期，请尽快处理。",o,null,true,false);
        if(!now.isBefore(deadline)){
            long bucket=workCalendar.elapsedMinutes(ruleId,deadline,now,continuous)/repeat;reminderOnce(order,kind+"_OVERDUE",anchor,bucket,"审核已逾期",o.get("order_no")+"的"+display+"已超过审核时限，请宿管尽快处理。",o,null,true,false);
        }
        if(!now.isBefore(escalatedAt)){
            long bucket=workCalendar.elapsedMinutes(ruleId,escalatedAt,now,continuous)/repeat;reminderOnce(order,kind+"_ESCALATED",anchor,bucket,"工单审核已升级",o.get("order_no")+"的"+display+"逾期未处理，已升级系统管理员代审。",o,null,true,true);
        }
    }
    private void remindDelaySupplement(long order,Map<String,Object>o,Map<String,Object>delay){
        LocalDateTime deadline=time(delay.get("supplement_deadline")),now=LocalDateTime.now();long ruleId=id(o.get("rule_id"));boolean continuous=false;if(now.isBefore(deadline))return;
        long interval=reminderInterval(rule(o)),elapsed=workCalendar.elapsedMinutes(ruleId,deadline,now,continuous),bucket=elapsed/interval;
        reminderOnce(order,"DELAY_SUPPLEMENT_OVERDUE",String.valueOf(id(delay.get("request_id"))),bucket,"延期申请补充已逾期",o.get("order_no")+"的延期申请仍等待维修人员确认预计时长，请宿管联系跟进。审核计时将在维修人员补充后继续。",o,null,true,true);
    }
    private void remindManual(long order,Map<String,Object>o){
        if(o.get("manual_since")==null)return;Map<String,Object>r=rule(o);LocalDateTime since=time(o.get("manual_since")),now=LocalDateTime.now();int interval=Math.max(1,(int)id(r.get("manual_reminder_minutes")));long elapsed=workCalendar.elapsedMinutes(id(r.get("rule_id")),since,now,false);if(elapsed<interval)return;long bucket=elapsed/interval;
        reminderOnce(order,"MANUAL",String.valueOf(since.toEpochSecond(ZoneOffset.UTC)),bucket,"待人工处理工单仍未处理",o.get("order_no")+"仍在待人工处理队列，原因："+manualReasonText(text(o,"manual_reason"))+"。请宿管尽快协调。",o,null,true,true);
    }
    private void remindFollowup(Map<String,Object> o,Map<String,Object> rule,String kind,Object start,String limit,String description,boolean admin){
        if(start==null)return;
        long order=id(o.get("order_id")),ruleId=id(o.get("rule_id"));
        LocalDateTime began=time(start),now=LocalDateTime.now(),due=workCalendar.addMinutes(ruleId,began,id(rule.get(limit)),false);
        if(now.isBefore(due))return;
        String adminFilter=admin?" AND EXISTS(SELECT 1 FROM system_admin_profile a WHERE a.admin_user_id=c.operator_user_id)":"";
        if(db.count("SELECT COUNT(*) FROM repair_coordination_log c WHERE order_id=? AND event_type='FOLLOWUP' AND created_at>=?"+adminFilter,order,began)>0)return;
        long bucket=workCalendar.elapsedMinutes(ruleId,due,now,false)/Math.max(1,id(rule.get(admin?"admin_coordination_minutes":"manual_reminder_minutes")));
        reminderOnce(order,"FOLLOW_"+kind,String.valueOf(began.toEpochSecond(ZoneOffset.UTC)),bucket,description+"待跟进",o.get("order_no")+"："+description+"，请记录联系结果或下一步安排。",o,null,!admin,true);
    }
    private void remindAssignmentQueue(long order,Map<String,Object>o){
        var r=rule(o);Object queued=o.get("assignment_queued_at");
        switch(text(o,"manual_reason")){
            case "NO_MATCH","NO_CANDIDATE" -> remindFollowup(o,r,"NO_MATCH",queued,"no_match_minutes","核查维修工种与负责楼栋",false);
            case "DISPATCH_FAILED" -> remindFollowup(o,r,"DISPATCH_FAILED",queued,"failed_dispatch_minutes","本轮邀请均未接手",false);
            case "OVERLOAD" -> remindFollowup(o,r,"CAPACITY",queued,"capacity_wait_minutes","维修人员满单",false);
        }
    }
    private String manualReasonText(String reason){return switch(reason){case "NO_MATCH","NO_CANDIDATE"->"暂无匹配人员";case "OVERLOAD"->"暂无空闲人员";case "REPAIR_TIMEOUT"->"维修超时";case "DELAY_EXPIRED_UNREVIEWED"->"延期预计完成时间已过且仍未审核";case "DISPATCH_FAILED"->"多次派单失败";case "MANUAL_ONLY"->"需人工指派";case "MANUAL_REJECTED"->"人工派单被拒绝";case "MANUAL_TIMEOUT"->"人工派单超时未确认";case "REWORK"->"重申工单需人工派单";default->reason.isBlank()?"等待人工协调":reason;};}
    @Transactional(isolation=Isolation.READ_COMMITTED) public void tick(){
        lockDispatchQueue();
        boolean hasPendingAssignments=false;
        for(var row:db.rows("SELECT order_id FROM repair_order WHERE current_status IN ('PENDING_REVIEW','PENDING_ASSIGN','PENDING_MANUAL','PENDING_ACCEPT','ACCEPTED','DELAYED','REPAIRED','CONFIRMED','PENDING_EDIT') OR EXISTS(SELECT 1 FROM repair_delay_request x WHERE x.order_id=repair_order.order_id AND x.current_status='PENDING') ORDER BY COALESCE(assignment_queued_at,manual_since,updated_at,created_at),order_id")){
            var o=locked(id(row.get("order_id")));long order=id(o.get("order_id"));String s=text(o,"current_status");var r=rule(o);LocalDateTime now=LocalDateTime.now();
            if(Set.of("PENDING_ASSIGN","ACCEPTED","DELAYED").contains(s)){
                var request=db.one("SELECT MAX(created_at) requested_at FROM repair_coordination_log WHERE order_id=? AND event_type='ADMIN_REQUEST'",order);
                remindFollowup(o,r,"ADMIN",request.get("requested_at"),"admin_coordination_minutes","管理员协调请求",true);
            }
            if(s.equals("PENDING_REVIEW")){LocalDateTime started=reviewStartedAt(order,o,isPendingRework(order));remindReview(order,o,started,isPendingRework(order)?"REWORK":"REVIEW",String.valueOf(started.toEpochSecond(ZoneOffset.UTC)));}
            boolean pendingDelay=db.count("SELECT COUNT(*) FROM repair_delay_request WHERE order_id=? AND current_status='PENDING'",order)>0;
            if(pendingDelay){var delay=db.one("SELECT request_id,created_at,supplement_requested_at,supplement_submitted_at,supplement_deadline FROM repair_delay_request WHERE order_id=? AND current_status='PENDING' ORDER BY request_id DESC LIMIT 1",order);if(delay.get("supplement_requested_at")==null||delay.get("supplement_submitted_at")!=null)remindReview(order,o,time(delay.get("created_at")),"DELAY",String.valueOf(delay.get("request_id")));else remindDelaySupplement(order,o,delay);}
            if(s.equals("PENDING_MANUAL"))remindManual(order,o);
            if(s.equals("PENDING_ASSIGN")){
                if("NO_MATCH".equals(o.get("manual_reason"))||"DISPATCH_FAILED".equals(o.get("manual_reason"))){List<Map<String,Object>> available=eligible(o).stream().filter(w->!attemptedInCurrentRound(order,id(w.get("repairer_user_id")))).toList();if(!available.isEmpty()){db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason=NULL,assignment_queued_at=COALESCE(assignment_queued_at,manual_since,NOW()),manual_since=NULL WHERE order_id=?",order);}}
                remindAssignmentQueue(order,o);hasPendingAssignments=true;
            }
            if(s.equals("PENDING_MANUAL")&&"OVERLOAD".equals(text(o,"manual_reason"))){db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',assignment_queued_at=COALESCE(assignment_queued_at,manual_since,NOW()),manual_since=NULL WHERE order_id=?",order);hasPendingAssignments=true;}
            else if(s.equals("PENDING_MANUAL")&&Set.of("NO_MATCH","DISPATCH_FAILED").contains(text(o,"manual_reason"))){List<Map<String,Object>> available=eligible(o).stream().filter(w->!attemptedInCurrentRound(order,id(w.get("repairer_user_id")))).toList();if(!available.isEmpty()){db.update("UPDATE repair_order SET current_status='PENDING_ASSIGN',manual_reason=NULL,assignment_queued_at=COALESCE(assignment_queued_at,manual_since,NOW()),manual_since=NULL WHERE order_id=?",order);hasPendingAssignments=true;}}
            if(s.equals("PENDING_ACCEPT")&&o.get("accept_deadline")!=null){LocalDateTime deadline=time(o.get("accept_deadline"));if(!now.isBefore(deadline)){
                db.update("UPDATE repair_dispatch SET dispatch_status='TIMEOUT',decided_at=NOW() WHERE dispatch_id=?",o.get("dispatch_id"));notice.send(List.of(id(o.get("repairer_user_id"))),"接单超时",o.get("order_no").toString());
                if("MANUAL".equals(db.one("SELECT dispatch_mode FROM repair_dispatch WHERE dispatch_id=?",o.get("dispatch_id")).get("dispatch_mode")))notice.managers(id(o.get("building_id")),"人工派单超时未确认",o.get("order_no")+"超过接单时限，系统将重新匹配其他合格人员。");
                reroute(o);hasPendingAssignments=true;
            }else if(workCalendar.minutesBetween(id(r.get("rule_id")),now,deadline,false)<=id(r.get("near_minutes"))){reminderOnce(order,"ACCEPT_NEAR",String.valueOf(id(o.get("dispatch_id"))),0,"维修派单即将超时",o.get("order_no")+"即将超过接单时限，请尽快确认接单或填写拒单原因。",o,List.of(id(o.get("repairer_user_id"))),false,false);}}
            if(Set.of("ACCEPTED","DELAYED").contains(s)&&o.get("repair_deadline")!=null){LocalDateTime deadline=time(o.get("repair_deadline"));if(!now.isBefore(deadline)){if(pendingDelay)reminderOnce(order,"DELAY_ORIGINAL_DUE",String.valueOf(o.get("dispatch_id")),0,"延期申请待审核，原维修期限已到",o.get("order_no")+"已到原维修期限，请宿管处理延期申请。",o,null,true,false);else {repairTimeout(o);remindFollowup(o,r,"REPAIR",deadline,"overdue_repair_minutes","维修超时",false);}}else if(workCalendar.minutesBetween(id(r.get("rule_id")),now,deadline,false)<=id(r.get("near_minutes"))){reminderOnce(order,"REPAIR_NEAR",String.valueOf(id(o.get("dispatch_id"))),0,"维修期限即将截止",o.get("order_no")+"的维修期限即将到达，请维修人员及时更新处理进度。",o,List.of(id(o.get("repairer_user_id"))),false,false);}}
            else if(s.equals("REPAIRED")){var result=db.one("SELECT GREATEST(created_at,COALESCE((SELECT MAX(reviewed_at) FROM repair_rework_request WHERE order_id=? AND request_status='WITHDRAWN'),created_at)) created_at FROM repair_result WHERE order_id=? ORDER BY result_id DESC LIMIT 1",order,order);LocalDateTime deadline=time(result.get("created_at")).plusDays(id(r.get("confirm_days")));if(!now.isBefore(deadline))confirmOrder(o,"AUTO");else if(!now.isBefore(deadline.minusMinutes(id(r.get("near_minutes"))))){reminderOnce(order,"CONFIRM_NEAR",String.valueOf(time(result.get("created_at")).toEpochSecond(ZoneOffset.UTC)),0,"维修结果待确认",o.get("order_no")+"的学生确认期限即将结束，请尽快确认维修结果。",o,List.of(id(o.get("student_id"))),false,false);}}
            else if(s.equals("CONFIRMED")){var confirmation=db.one("SELECT confirmed_at FROM repair_confirmation WHERE order_id=?",order);LocalDateTime deadline=time(confirmation.get("confirmed_at")).plusDays(id(r.get("confirm_days")));if(!now.isBefore(deadline)){defaultEvaluation(order);db.update("UPDATE repair_order SET current_status='ARCHIVED',archived_at=NOW(),archive_reason='EVALUATION_DEFAULTED' WHERE order_id=?",order);studentNotice(o,"评价期限已过，系统按规则记5分并归档");}else if(!now.isBefore(deadline.minusMinutes(id(r.get("near_minutes"))))){reminderOnce(order,"EVALUATION_NEAR",String.valueOf(time(confirmation.get("confirmed_at")).toEpochSecond(ZoneOffset.UTC)),0,"维修评价即将截止",o.get("order_no")+"的评价期限即将结束，请尽快评价。",o,List.of(id(o.get("student_id"))),false,false);}}
            else if(s.equals("PENDING_EDIT")){var audits=db.rows("SELECT created_at FROM repair_audit WHERE order_id=? AND result='RETURNED' ORDER BY audit_id DESC LIMIT 1",order);if(!audits.isEmpty()){LocalDateTime deadline=time(audits.get(0).get("created_at")).plusDays(id(r.get("edit_days")));if(!now.isBefore(deadline)){db.update("UPDATE repair_order SET current_status='CLOSED',archived_at=NOW(),archive_reason='EDIT_EXPIRED' WHERE order_id=?",order);studentNotice(o,"未按期修改，已关闭归档");}else if(!now.isBefore(deadline.minusMinutes(id(r.get("near_minutes"))))){reminderOnce(order,"EDIT_NEAR",String.valueOf(time(audits.get(0).get("created_at")).toEpochSecond(ZoneOffset.UTC)),0,"报修修改即将截止",o.get("order_no")+"的补充修改期限即将结束，请尽快提交。",o,List.of(id(o.get("student_id"))),false,false);}}}
        }
        if(hasPendingAssignments)processPendingAssignments(0);
    }
}
