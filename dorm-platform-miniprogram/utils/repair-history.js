// Repair details use the same display model in the student, staff and mobile views.
function repairHistoryForDisplay(order) {
  const rounds = [];
  const files = order.files || [];
  const used = new Set();
  function round(number) {
    while (rounds.length < number) {
      const sections = { '申请记录': [], '审核记录': [], '派单记录': [] };
      if (order.coordinationLogs) sections['协调记录'] = [];
      Object.assign(sections, { '异常记录': [], '延期记录': [], '维修结果': [], '紧急来电': [] });
      rounds.push({number: rounds.length + 1, label: rounds.length ? '重申维修' : '首次报修', sections});
    }
    return rounds[number - 1];
  }
  function add(target, section, values, photos = []) {
    for (const f of photos) used.add(f.file_id);
    const fields = Object.entries(values).filter(([, value]) => value != null && value !== '')
      .map(([label,value]) => ({ label, value: String(value).replace(/^(\d{4}-\d\d-\d\d)T(\d\d:\d\d)/, '$1 $2') }));
    const entry = {fields, files:photos};
    target.sections[section].push(entry);
    return entry;
  }

  const first = round(1);
  const versions = order.versions || [];
  const fault = files.filter(f => f.purpose === 'FAULT');
  const reviewed = new Set();
  // Keep the version considered by each reviewer, plus the currently pending submission.
  for (const audit of order.audits || []) {
    const passed = audit.result === 'APPROVED';
    const version = versions.filter(v => v.submitted_at <= audit.created_at).pop();
    if (version) reviewed.add(version);
    add(first, '审核记录', {审核结论:passed?'审核通过':'退回修改', 审核时间:audit.created_at, 审核人:audit.reviewer_name, 审核意见:audit.reason});
    if (passed) break;
  }
  const requests = order.reworkRequests || [];
  const last = versions[versions.length - 1];
  if (last && order.current_status === 'PENDING_REVIEW' && !requests.some(r => r.request_status === 'PENDING')) reviewed.add(last);
  for (const v of reviewed) add(first, '申请记录', {提交时间:v.submitted_at, 申请人:order.student_name, 报修标题:v.title, 故障说明:v.description}, v === last ? fault : []);
  if (!reviewed.size || (fault.length && !used.has(fault[0].file_id))) {
    if (order.description || fault.length) {
      first.sections['报修材料'] = [];
      add(first,'报修材料',{报修标题:order.title,故障说明:order.description},fault);
    }
  }

  const decisions = {PENDING:'待审核', APPROVED:'审核通过', REJECTED:'审核驳回', CANCELLED:'已关闭'};
  const approvals = [], reworkStarts = [];
  let attempt = 0;
  for (const r of requests) {
    if (r.request_status === 'WITHDRAWN') {
      for (const f of r.photos || []) used.add(f.file_id);
      continue;
    }
    const target = round(approvals.length + 2);
    if (!attempt) reworkStarts.push(r.created_at);
    const decision = decisions[r.request_status] || '已记录';
    target.label = '重申 · ' + decision;
    const name = '第 ' + (++attempt) + ' 次重申';
    add(target,'申请记录',{申请事项:name,提交时间:r.created_at,申请人:order.student_name,重申原因:r.reason,审核状态:decision},r.photos || []);
    if (r.reviewed_at) add(target,'审核记录',{审核事项:name,审核结论:decision,审核时间:r.reviewed_at,审核人:r.reviewer_name,审核意见:r.review_reason});
    if (r.request_status === 'APPROVED') { approvals.push(r.reviewed_at); attempt = 0; }
  }
  const roundAt = (at, starts = approvals) => round(1 + starts.filter(start => start && at >= start).length);
  for (const c of order.emergencyCalls || []) {
    const entry = add(roundAt(c.received_at,reworkStarts),'紧急来电',{来电时间:c.received_at,响应人:c.responder,情况与处置:c.situation,登记时间:c.recorded_at});
    entry.callId = c.call_id ?? c.callId ?? '';
  }
  const dispatchRounds = new Map();
  const dispatchLabels = {PENDING:'待接单', ACCEPTED:'已接单', REJECTED:'已拒单', TIMEOUT:'超时未处理', REWORKED:'已接单', RECALLED: '系统已撤回邀请', HANDED_OVER:'已交接', REPAIR_TIMEOUT:'维修超时', DELAY_EXPIRED:'延期超时'};
  let completed = 0;
  for (const d of order.dispatches || []) {
    const target = d.dispatch_status === 'REWORKED' ? round(++completed) : roundAt(d.created_at);
    dispatchRounds.set(d.dispatch_id,target);
    const fields = {派单方式:d.dispatch_mode === 'AUTO' ? '自动派单' : '人工派单', 维修人员:d.repairer_name, 派单时间:d.created_at};
    if (['ACCEPTED','REWORKED','HANDED_OVER'].includes(d.dispatch_status)) fields.接单时间 = d.decided_at;
    if (d.dispatch_status === 'REJECTED') fields.拒单时间 = d.decided_at;
    fields.办理状态 = dispatchLabels[d.dispatch_status];
    fields.处理原因 = d.decision_reason;
    add(target,'派单记录',fields);
  }
  for (const c of order.coordinationLogs || []) {
    const request = '宿管请求系统管理员协调。';
    const prefix = request + '当前情况：';
    const hasSituation = (!c.event_type || c.event_type === 'ADMIN_REQUEST') && c.note?.startsWith(prefix);
    add(roundAt(c.created_at), '协调记录', {
      跟进人: c.operator_name,
      跟进时间: c.created_at,
      处理情况: hasSituation ? request : c.note,
      当前情况: hasSituation ? c.note.slice(prefix.length) : null
    });
  }
  const exceptions = {REPAIR_TIMEOUT:'维修超时', DELAYED_COMPLETION:'延期后完工', DELAY_EXPIRED_UNREVIEWED:'延期审核逾期'};
  for (const e of order.exceptions || []) add(dispatchRounds.get(e.dispatch_id) || roundAt(e.created_at),'异常记录',{异常类型:exceptions[e.exception_type],记录时间:e.created_at,异常说明:e.reason});
  for (const d of order.delays || []) {
    const target = dispatchRounds.get(d.dispatch_id) || roundAt(d.created_at);
    add(target,'延期记录',{申请人:d.repairer_name,申请时间:d.created_at,延期原因:d.reason,原维修截止:d.original_deadline,预计还需:d.requested_minutes!=null?d.requested_minutes+' 分钟':null,审核状态:decisions[d.current_status],审核时间:d.reviewed_at,审核意见:d.review_reason,批准后截止:d.current_status==='APPROVED'?d.expected_finish_at:null},(order.delayFiles || []).filter(f=>f.request_id===d.request_id));
  }
  for (const [i,r] of (order.resultHistory || []).entries()) add(round(r.round_no || i+1),'维修结果',{维修人员:r.repairer_name,完工时间:r.created_at,维修说明:r.result_text},r.photos || []);

  const legacyEvidence = [];
  for (const [purpose,title] of Object.entries({REWORK:'重申问题现场',RESULT:'完工现场',DELAY:'延期现场'})) {
    const photos = files.filter(f=>f.purpose===purpose && !used.has(f.file_id));
    if (!photos.length) continue;
    const note = '旧工单仅保存了照片用途，无法核实对应的提交记录。';
    if (purpose==='REWORK' && rounds.length===2) add(round(2),'申请记录',{照片用途:title,来源说明:note},photos);
    else legacyEvidence.push({title,note,files:photos});
  }
  return {rounds,legacyEvidence};
}

module.exports = { repairHistoryForDisplay };
