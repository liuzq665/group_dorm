package com.dorm.platform.repair.service;

import java.time.LocalDateTime;
import java.util.*;
import static com.dorm.platform.common.Input.time;

/** A rejected or withdrawn request remains one attempt in the same prospective repair round. */
final class RepairHistory {
    record Entry(String title, String note, Object at, List<Map<String,Object>> files) {}
    record Round(int number, String label, Map<String,List<Entry>> sections) {
        void add(String section,String title,Object note,Object at,List<Map<String,Object>> files) {
            sections.computeIfAbsent(section,key->new ArrayList<>()).add(new Entry(title,Objects.toString(note,""),at,files));
        }
    }
    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> rows(Map<String,Object> row,String key) {
        return (List<Map<String,Object>>)row.getOrDefault(key,List.of());
    }
    private static final Map<String,String> REQUEST=Map.of("PENDING","待审核","APPROVED","审核通过","REJECTED","审核驳回","WITHDRAWN","学生已撤回");
    private static final Map<String,String> DISPATCH=Map.of("PENDING","待接单","ACCEPTED","已接单","REJECTED","已拒单","TIMEOUT","超时未处理","REWORKED","已接单","RECALLED","系统已撤回邀请","HANDED_OVER","已交接","REPAIR_TIMEOUT","维修超时","DELAY_EXPIRED","延期超时");
    private final List<Round> rounds=new ArrayList<>();
    private final List<LocalDateTime> approvals=new ArrayList<>();
    private final boolean manager;
    private RepairHistory(boolean manager){this.manager=manager;}
    private Round round(int number) {
        while(rounds.size()<number) {
            var sections=new LinkedHashMap<String,List<Entry>>();
            for(String name:List.of("申请记录","审核记录","派单记录","协调记录","异常记录","延期记录","维修结果")) {
                if(manager || !name.equals("协调记录")) sections.put(name,new ArrayList<>());
            }
            rounds.add(new Round(rounds.size()+1,rounds.isEmpty()?"首次报修":"重申维修",sections));
        }
        return rounds.get(number-1);
    }
    private Round at(Object stamp) {
        int number=1;
        for(var approval:approvals) if(!time(stamp).isBefore(approval)) number++;
        return round(number);
    }
    static List<Round> build(Map<String,Object> order) {
        return new RepairHistory(order.containsKey("coordinationLogs")).collect(order);
    }
    private List<Round> collect(Map<String,Object> order) {
        var files=rows(order,"files");
        var fault=files.stream().filter(f->"FAULT".equals(f.get("purpose"))).toList();
        var versions=rows(order,"versions");
        if(versions.isEmpty()) {
            round(1).add("申请记录","DRAFT".equals(order.get("current_status"))?"报修草稿":"报修申请",order.get("description"),order.get("created_at"),fault);
        }
        for(int i=0;i<versions.size();i++){
            var v=versions.get(i);
            round(1).add("申请记录",i==0?"首次提交":"修改后重新提交",v.get("description"),v.get("submitted_at"),i==versions.size()-1?fault:List.of());
        }
        // Initial reviews end with the first approval. Each subsequent rework has its own review record.
        for(var audit:rows(order,"audits")){
            boolean passed="APPROVED".equals(audit.get("result"));
            round(1).add("审核记录",passed?"审核通过":"退回修改",audit.get("reason"),audit.get("created_at"),List.of());
            if(passed) break;
        }
        int attempt=0;
        for(var request:rows(order,"reworkRequests")){
            var target=round(approvals.size()+2);
            String name="第 "+(++attempt)+" 次重申";
            String status=Objects.toString(request.get("request_status"));
            String decision=REQUEST.getOrDefault(status,"已记录");
            rounds.set(target.number()-1,new Round(target.number(),"重申 · "+decision,target.sections()));
            target.add("申请记录",name+" · "+decision,request.get("reason"),request.get("created_at"),rows(request,"photos"));
            if(request.get("reviewed_at")!=null && !"WITHDRAWN".equals(status))
                target.add("审核记录",name+" · "+decision,request.get("review_reason"),request.get("reviewed_at"),List.of());
            if("APPROVED".equals(status)){approvals.add(time(request.get("reviewed_at")));attempt=0;}
        }
        var dispatchRounds=new HashMap<Object,Round>();
        int completedBefore=0;
        for(var dispatch:rows(order,"dispatches")){
            String decision=Objects.toString(dispatch.get("dispatch_status"));
            Round target=at(dispatch.get("created_at"));
            // The previous invitation and the next approval may have identical second-resolution timestamps.
            if("REWORKED".equals(decision)) target=round(++completedBefore);
            dispatchRounds.put(dispatch.get("dispatch_id"),target);
            String mode="AUTO".equals(dispatch.get("dispatch_mode"))?"自动派单":"人工派单";
            String title=mode+" · "+dispatch.get("repairer_name")+" · "+DISPATCH.getOrDefault(decision,"已记录");
            target.add("派单记录",title,dispatch.get("decision_reason"),dispatch.get("created_at"),List.of());
        }
        for(var record:rows(order,"coordinationLogs"))
            at(record.get("created_at")).add("协调记录",Objects.toString(record.get("operator_name"),"协调跟进"),record.get("note"),record.get("created_at"),List.of());
        for(var record:rows(order,"exceptions"))
            dispatchRounds.getOrDefault(record.get("dispatch_id"),at(record.get("created_at"))).add("异常记录","异常情况",record.get("reason"),record.get("created_at"),List.of());
        for(var result:rows(order,"resultHistory"))
            round(((Number)result.get("round_no")).intValue()).add("维修结果","维修完成 · "+result.get("repairer_name"),result.get("result_text"),result.get("created_at"),rows(result,"photos"));
        var delayFiles=rows(order,"delayFiles");
        for(var delay:rows(order,"delays")){
            var target=dispatchRounds.getOrDefault(delay.get("dispatch_id"),at(delay.get("created_at")));
            String state=Objects.toString(delay.get("current_status"));
            String title=Map.of("PENDING","待审核","APPROVED","已批准","REJECTED","已驳回","CANCELLED","已关闭").getOrDefault(state,"已记录");
            var evidence=delayFiles.stream().filter(f->Objects.equals(f.get("request_id"),delay.get("request_id"))).toList();
            String note=Objects.toString(delay.get("reason"),"");
            if(delay.get("requested_minutes")!=null) note+=" · 预计还需 "+delay.get("requested_minutes")+" 分钟";
            if(delay.get("original_deadline")!=null) note+=" · 原维修截止 "+Objects.toString(delay.get("original_deadline")).replace('T',' ');
            target.add("延期记录","申请延期 · "+title,note,delay.get("created_at"),evidence);
            if(delay.get("reviewed_at")!=null) target.add("延期记录",title,delay.get("review_reason"),delay.get("reviewed_at"),List.of());
        }
        // Keep unattached legacy evidence accessible without attributing it to an individual submission.
        var used=new HashSet<Object>();
        for(var round:rounds) for(var entries:round.sections().values()) for(var entry:entries)
            for(var file:entry.files()) used.add(file.get("file_id"));
        var legacy=new ArrayList<Entry>();
        for(String purpose:List.of("REWORK","RESULT","DELAY")){
            var unmatched=files.stream().filter(f->purpose.equals(f.get("purpose"))&&!used.contains(f.get("file_id"))).toList();
            if(unmatched.isEmpty()) continue;
            String label=Map.of("REWORK","重申问题现场","RESULT","完工现场","DELAY","延期现场").get(purpose);
            String explanation="旧工单仅保存了照片用途，无法核实对应的提交记录。";
            if(purpose.equals("REWORK") && rounds.size()==2)
                round(2).add("申请记录",label,explanation,null,unmatched);
            else legacy.add(new Entry(label,explanation,null,unmatched));
        }
        order.put("legacyEvidence",legacy);
        return rounds;
    }
}
