import { repairHistoryForDisplay } from './repair-history.js';
﻿import { api,post,put,role,state,esc,button,field,select,check,table,modal,photoField,upload,photos,render,notify,download,selectedRows,selectableRowsTable } from './app.js';

const repairStateLabels={DRAFT:'草稿',PENDING_REVIEW:'待审核',PENDING_EDIT:'待修改',PENDING_ASSIGN:'待派单',PENDING_ACCEPT:'待接单',ACCEPTED:'维修中',DELAYED:'维修中',REPAIRED:'待学生确认',CONFIRMED:'已确认',ARCHIVED:'已归档',PENDING_MANUAL:'需人工跟进',CLOSED:'已关闭',CANCELLED:'已撤销'};
const manualReasonLabels={NO_MATCH:'暂无匹配人员',NO_CANDIDATE:'暂无匹配人员',OVERLOAD:'暂无空闲人员',DISPATCH_FAILED:'多次派单失败',MANUAL_ONLY:'需要人工指派',MANUAL_REJECTED:'人工邀请被拒绝',MANUAL_TIMEOUT:'人工邀请超时未确认',REWORK:'重申待派单',REPAIR_TIMEOUT:'维修超时',DELAY_EXPIRED_UNREVIEWED:'延期审核逾期'};
const manualCategories=[['','全部跟进类型'],['DISPATCH_COORDINATION','派单协调'],['REPAIR_EXCEPTION','维修超时'],['AUDIT_OVERDUE','审核逾期']];
const manualReasonOptions=[
 ['NO_MATCH','暂无匹配人员','DISPATCH_COORDINATION'],['OVERLOAD','暂无空闲人员','DISPATCH_COORDINATION'],['DISPATCH_FAILED','多次派单失败','DISPATCH_COORDINATION'],
 ['REPAIR_TIMEOUT','维修超时','REPAIR_EXCEPTION'],['AUDIT_OVERDUE','审核逾期','AUDIT_OVERDUE']
];
const delayLabels={NONE:'没有延期申请',PENDING:'延期申请待审核',APPROVED:'延期已批准',REJECTED:'延期申请未通过',CANCELLED:'维修按原期限完成，申请已关闭'};
const manualReason=value=>manualReasonLabels[value]||value||'-';
function manualCategory(row){
 const reason=row.manual_reason;
 if(row.review_overdue||reason==='DELAY_EXPIRED_UNREVIEWED'||row.manual_category==='AUDIT_OVERDUE')return 'AUDIT_OVERDUE';
 if(['DISPATCH_COORDINATION','REPAIR_EXCEPTION'].includes(row.manual_category))return row.manual_category;
 const repairDeadline=(row.deadline_items||[]).find(item=>item.deadline_type==='维修');
 if(reason==='REPAIR_TIMEOUT'||repairDeadline?.time_status==='OVERDUE')return 'REPAIR_EXCEPTION';
 return 'DISPATCH_COORDINATION';
}
function manualReasonMatches(row,reason){
 if(reason==='NO_MATCH')return ['NO_MATCH','NO_CANDIDATE'].includes(row.manual_reason);
 if(reason==='AUDIT_OVERDUE')return row.review_overdue||row.manual_reason==='DELAY_EXPIRED_UNREVIEWED';
 if(reason==='REPAIR_TIMEOUT')return manualCategory(row)==='REPAIR_EXCEPTION';
 return row.manual_reason===reason;
}

export async function repairPage(){
 const filters=state.data.repairFilters||{};
 if(filters.status==='AUDIT_OVERDUE'){
  filters.status='PENDING_MANUAL';filters.manualCategory='AUDIT_OVERDUE';filters.manualReason='';
 }
 const cached=state.data.reuseRepairRows&&state.data.repairDataset;
 delete state.data.reuseRepairRows;
 const [currentRows,archivedRows,catalog,buildings]=cached||await Promise.all([api('/repair-orders'),api('/repair-history'),api('/repair-catalog'),api('/buildings').catch(()=>[])]);
 state.data.repairDataset=[currentRows,archivedRows,catalog,buildings];
 const historyRows=[...archivedRows,...currentRows.filter(row=>row.current_status==='CONFIRMED')];
 const activeRows=role()==='REPAIRER'?currentRows.filter(row=>String(row.repairer_user_id)===String(state.user.id)):currentRows;
 state.data.allRepairs=activeRows;state.data.allRepairHistory=historyRows;state.data.catalog=catalog;state.data.repairBuildings=buildings;
 const groups=repairGroups(role()),flatTabs=groups.flatMap(group=>group.tabs),selected=filters.status||defaultRepairTab(role()),definition=flatTabs.find(tab=>tab.key===selected)||flatTabs[0];
 const pool=(definition.group==='history'?historyRows:activeRows).filter(row=>repairTabMatches(row,definition.key)).map(row=>queueDeadline(row,definition.key)),filtered=filterRepairRows(pool,filters),rows=sortRepairRows(filtered,filters.sortBy||defaultSort(definition),definition.key);
 state.data.repairs=rows;state.data.repairHistory=historyRows;state.data.repairFilters={...filters,status:definition.key};
 const tabs=groups.map(group=>`<div class="repair-tab-group"><span class="repair-tab-group-title">${group.label}</span><nav class="repair-status-tabs" aria-label="${group.label}">${group.tabs.map(tab=>`<button type="button" class="secondary ${definition.key===tab.key?'active':''}" data-action="repair-status" data-id="${tab.key}">${tab.label}<span class="tab-count">${(tab.group==='history'?historyRows:activeRows).filter(row=>repairTabMatches(row,tab.key)).length}</span></button>`).join('')}</nav></div>`).join('');
 const manualCategoryTabs=definition.key==='PENDING_MANUAL'?`<nav class="repair-attention-categories" aria-label="人工跟进类别">${manualCategories.map(([key,label])=>{const count=key?pool.filter(row=>manualCategory(row)===key).length:pool.length;return `<button type="button" class="secondary ${String(filters.manualCategory||'')===key?'active':''}" data-action="repair-manual-category" data-id="${key||'ALL'}">${label}<span class="tab-count">${count}</span></button>`;}).join('')}</nav>`:'';
 const tableRows=rows.map(row=>decorateQueueRow({...row,_queueTab:definition.key},definition.key));
 const columns=[['work_info','工单信息'],['work_classification','工单分类'],['current_progress','当前进度'],['deadline_summary','时限']];
 if(definition.key==='CONFIRMED'&&role()!=='REPAIRER')columns.push(['confirmed_score_label','学生评分']);
 const pageSize=role()==='DORM_MANAGER'?8:undefined;
 const orderTable=selectableRowsTable(tableRows,columns,actions,'order_id','repairs',pageSize).replace('class="table-wrap table-component bulk-table"',`class="table-wrap table-component bulk-table repair-orders-table repair-orders-${role().toLowerCase()}"`);
 const history=definition.group==='history';
 return `<section class="panel repair-workspace"><div class="toolbar"><h3>${history?'报修历史':role()==='STUDENT'?'我的报修':role()==='REPAIRER'?'维修任务':'报修工单'}</h3><div class="actions">${role()==='STUDENT'?button('新建报修','repair-create'):''}${role()==='REPAIRER'?button('维修统计','repairer-stats-open'):''}${button('批量导出','repair-export')}</div></div><div class="repair-status-groups">${tabs}</div><header class="repair-queue-heading"><h3>${esc(definition.label)}</h3><span>${history?'已确认、已关闭和已撤销的工单记录。':definition.group==='review'?'集中查看新申、重申和延期审核事项。':definition.key==='PENDING_MANUAL'?'按派单协调、维修超时和审核逾期分类，工单仍保留原业务状态。':''}</span></header>${manualCategoryTabs}<form id="repair-filter-form" class="filter-grid repair-queue-filters">${queueFilters(definition,filters)}<div class="filter-actions"><button class="secondary" type="reset" data-filter-clear="repair-filter-form">重置筛选</button></div></form><div class="repair-result-count"><span>共 ${rows.length} 张工单</span></div>${orderTable}</section>`;
}
function queueFilters(definition,filters){
 const fields=[field('keyword','工单号 / 标题','search',filters.keyword||'',false)];
 const buildings=state.data.repairBuildings||[];
 if(role()==='ADMIN'||role()==='REPAIRER'&&buildings.length>1)fields.push(select('building','楼栋',[['','全部楼栋'],...buildings.map(building=>[building.building_id,building.building_name])],filters.building||'',false,false));
 const needsKind=!['DRAFT'].includes(definition.key);
 if(definition.group==='review'&&definition.key!=='DELAY_PENDING')fields.push(select('auditItem','审核事项',[['','全部审核事项'],['NEW','新申'],['REWORK','重申']],filters.auditItem||'',false,false));
 else if(needsKind)fields.push(select('repairKind','工单性质',[['','全部工单性质'],['NEW','新申'],['REWORK','重申']],filters.repairKind||'',false,false));
 if(definition.key==='PENDING_ASSIGN')fields.push(select('assignmentCondition','候派情况',[['','全部候派情况'],['NORMAL','正常候派'],['NO_MATCH','暂无匹配人员'],['OVERLOAD','暂无空闲人员'],['DISPATCH_FAILED','多次派单失败']],filters.assignmentCondition||'',false,false));
 fields.push(select('urgency','紧急程度',[['','全部紧急程度'],['URGENT','申急'],['NORMAL','普通']],filters.urgency||'',false,false));
 if(definition.key==='IN_REPAIR')fields.push(select('delayStatus','延期申请状态',[['','全部延期状态'],...Object.entries(delayLabels)],filters.delayStatus||'',false,false));
 if(definition.key==='PENDING_MANUAL'){
  fields.push(`<input type="hidden" name="manualCategory" value="${esc(filters.manualCategory||'')}">`);
  const reasons=manualReasonOptions.filter(([,label,category])=>!filters.manualCategory||category===filters.manualCategory).map(([value,label])=>[value,label]);
  fields.push(select('manualReason','具体原因',[['','全部原因'],...reasons],filters.manualReason||'',false,false));
 }
 const hasDeadline=!['PENDING_ASSIGN','PENDING_MANUAL','DRAFT'].includes(definition.key)&&definition.group!=='history';
 if(hasDeadline)fields.push(select('timeStatus','截止状态',[['','全部截止状态'],['OVERDUE','已逾期'],['NEAR','临近截止'],['ON_TIME','未临近']],filters.timeStatus||'',false,false));
 const sortOptions=definition.key==='PENDING_REVIEW'
  ? [['DEADLINE','截止状态优先'],['URGENT','申急优先'],['WAITING','等待时间最长']]
  : definition.group==='history'?[['NEWEST','完成时间最新'],['OLDEST','完成时间最早'],['URGENT','申急优先']]:definition.key==='PENDING_ASSIGN'?[['QUEUE','派单优先顺序'],['WAITING','等待时间最长'],['URGENT','申急优先']]:definition.key==='PENDING_MANUAL'||definition.key==='DRAFT'?[['WAITING','等待时间最长'],['URGENT','申急优先'],['NEWEST','最近进入队列']]:[['DEADLINE','截止状态优先'],['WAITING','等待时间最长'],['URGENT','申急优先']];
 const selectedSort=sortOptions.some(([value])=>value===filters.sortBy)?filters.sortBy:defaultSort(definition);
 fields.push(select('sortBy','排序',sortOptions,selectedSort,false,false));
 return fields.join('');
}
function repairGroups(roleCode){
 const working=roleCode==='ADMIN'||roleCode==='DORM_MANAGER'?[['PENDING_EDIT','待修改'],['PENDING_ASSIGN','待派单'],['PENDING_MANUAL','待人工处理'],['PENDING_ACCEPT','待接单'],['IN_REPAIR','维修中'],['PENDING_CONFIRM','待学生确认']]:roleCode==='REPAIRER'?[['PENDING_ACCEPT','待接单'],['IN_REPAIR','维修中'],['PENDING_CONFIRM','待学生确认']]:[['DRAFT','草稿'],['PENDING_EDIT','待修改'],['PENDING_REVIEW','待审核'],['PENDING_ASSIGN','待派单'],['PENDING_MANUAL','待人工处理'],['PENDING_ACCEPT','待接单'],['IN_REPAIR','维修中'],['PENDING_CONFIRM','待学生确认']];
 const groups=[{key:'working',label:'办理中',tabs:working.map(([key,label])=>({key,label:key==='PENDING_MANUAL'?'需人工跟进':label,group:'working'}))}];
 if(['ADMIN','DORM_MANAGER'].includes(roleCode))groups.push({key:'review',label:'审核队列',tabs:[{key:'PENDING_REVIEW',label:'报修待审核',group:'review'},{key:'DELAY_PENDING',label:'延期申请待审核',group:'review'}]});
 groups.push({key:'history',label:'报修历史',tabs:[{key:'CONFIRMED',label:'已确认',group:'history'},{key:'CLOSED',label:'已关闭',group:'history'},{key:'CANCELLED',label:'已撤销',group:'history'}]});return groups;
}
function defaultRepairTab(roleCode){return roleCode==='ADMIN'?'PENDING_MANUAL':roleCode==='DORM_MANAGER'?'PENDING_REVIEW':roleCode==='REPAIRER'?'PENDING_ACCEPT':'PENDING_REVIEW';}
function defaultSort(definition){
 if(['DORM_MANAGER','ADMIN'].includes(role()) && (definition.group==='review' || definition.key==='PENDING_MANUAL'))return 'URGENT';
 if(definition.group==='history')return 'NEWEST';if(definition.key==='PENDING_ASSIGN')return 'QUEUE';if(definition.key==='PENDING_MANUAL'||definition.key==='DRAFT')return 'WAITING';return 'DEADLINE';}
function repairTabMatches(row,key){const status=row.current_status;if(key==='IN_REPAIR')return ['ACCEPTED','DELAYED'].includes(status);if(key==='PENDING_CONFIRM')return status==='REPAIRED';if(key==='DELAY_PENDING')return Boolean(row.delay_pending);if(key==='PENDING_MANUAL')return Boolean(row.manual_attention)||Boolean(row.review_overdue)||status==='PENDING_MANUAL';if(key==='CONFIRMED')return ['CONFIRMED','ARCHIVED'].includes(status);return status===key;}
function queueDeadline(row, tab){
 const deadlineType=tab==='DELAY_PENDING'?(row.delay_pending?'延期申请审核':'审核'):tab==='IN_REPAIR'?'维修':null;
 const item=deadlineType&&(row.deadline_items||[]).find(deadline=>deadline.deadline_type===deadlineType);
 return item?{...row,time_status:item.time_status,deadline_at:item.deadline_at,queue_started_at:item.started_at,sort_wait_minutes:item.elapsed_minutes}:row;
}
function filterRepairRows(rows,filters={}){
 const keyword=String(filters.keyword||'').trim().toLowerCase();
 return rows.filter(row=>{
  if(keyword&&!`${row.order_no||''} ${row.title||''}`.toLowerCase().includes(keyword))return false;
  if(filters.building&&String(row.building_id)!==String(filters.building))return false;
  const delay=Boolean(row.delay_pending);
  if(filters.auditItem==='NEW'&&(row.rework||delay))return false;
  if(filters.auditItem==='REWORK'&&(!row.rework||delay))return false;
  if(filters.auditItem==='DELAY'&&!delay)return false;
  if(!filters.auditItem&&filters.repairKind==='NEW'&&row.rework)return false;
  if(!filters.auditItem&&filters.repairKind==='REWORK'&&!row.rework)return false;
  if(filters.assignmentCondition){
   const condition=manualReasonMatches(row,'NO_MATCH')?'NO_MATCH':row.manual_reason||'NORMAL';
   if(filters.assignmentCondition!==condition)return false;
  }
  if(filters.delayStatus&&filters.delayStatus!==(row.delay_pending?'PENDING':row.delay_status||'NONE'))return false;
  if(filters.manualCategory&&manualCategory(row)!==filters.manualCategory)return false;
  if(filters.manualReason&&!manualReasonMatches(row,filters.manualReason))return false;
  if(filters.urgency==='URGENT'&&!row.urgent)return false;
  if(filters.urgency==='NORMAL'&&row.urgent)return false;
  if(filters.timeStatus&&filters.timeStatus!==row.time_status)return false;
  return true;
 });
}
function compareReviewPriority(a, b, sortBy) {
  const rank = { OVERDUE: 0, NEAR: 1, ON_TIME: 2 };
  const submitted = row => String(row.rework_started_at || row.latest_submitted_at || row.queue_started_at || row.created_at || '');
  const deadlineStatus = (rank[a.time_status] ?? 3) - (rank[b.time_status] ?? 3);
  const urgency = Number(b.urgent || 0) - Number(a.urgent || 0);
  return (sortBy === 'URGENT' ? urgency || deadlineStatus : deadlineStatus || urgency)
    || Number(b.rework || 0) - Number(a.rework || 0)
    || String(a.deadline_at || '9999').localeCompare(String(b.deadline_at || '9999'))
    || submitted(a).localeCompare(submitted(b))
    || a.order_id - b.order_id;
}
function dispatchPriority(row) {
 if (row.dispatch_priority != null) return Number(row.dispatch_priority);
 if (row.urgent) return 1;
 if (row.dispatch_failure_count > 0) return 2;
 if (row.assignment_wait_overdue) return 3;
 return row.rework ? 4 : 5;
}
const priorityNames = ['', '申急', '拒单或接单超时后重新匹配', '已达候派提醒时间', '重申', '普通新申'];
function dispatchPriorityText(row) {
 const priority = dispatchPriority(row);
 return '派单优先级 ' + priority + ' · ' + priorityNames[priority];
}
function compareDispatchPriority(a, b) {
  const entered = row => String(row.assignment_queued_at || row.queue_started_at || row.manual_since || row.created_at || '');
  return dispatchPriority(a) - dispatchPriority(b) || entered(a).localeCompare(entered(b)) || a.order_id - b.order_id;
}
function sortRepairRows(rows, sort, tab) {
  if (tab === 'PENDING_ASSIGN' && ['URGENT', 'QUEUE'].includes(sort)) return [...rows].sort(compareDispatchPriority);
  const sorted = sortByTimeAndUrgency(rows, sort, tab);
  if (tab !== 'PENDING_MANUAL' || sort !== 'URGENT') return sorted;
  // Keep audit and repair follow-ups in their existing positions.
  const assignments = sorted.filter(row => row.current_status === 'PENDING_ASSIGN').sort(compareDispatchPriority);
  let next = 0;
  return sorted.map(row => row.current_status === 'PENDING_ASSIGN' ? assignments[next++] : row);
}
function sortByTimeAndUrgency(rows,sort,tab){
 if(tab==='PENDING_REVIEW' && ['DEADLINE', 'URGENT'].includes(sort)) return [...rows].sort((a, b) => compareReviewPriority(a, b, sort));
 const statusRank={OVERDUE:0,NEAR:1,ON_TIME:2,NO_DEADLINE:3},time=row=>String(row.completed_at||row.queue_started_at||row.delay_started_at||row.latest_submitted_at||row.created_at||'');return [...rows].sort((a,b)=>{if(sort==='NEWEST')return time(b).localeCompare(time(a));if(sort==='OLDEST')return time(a).localeCompare(time(b));if(sort==='WAITING')return Number(b.assignment_wait_minutes??b.manual_wait_minutes??b.sort_wait_minutes??b.deadline_items?.[0]?.elapsed_minutes??0)-Number(a.assignment_wait_minutes??a.manual_wait_minutes??a.sort_wait_minutes??a.deadline_items?.[0]?.elapsed_minutes??0);if(sort==='URGENT'){const urgency=Number(b.urgent||0)-Number(a.urgent||0);if(urgency)return urgency;}const rank=(statusRank[a.time_status]??3)-(statusRank[b.time_status]??3);if(rank)return rank;const deadline=String(a.deadline_at||'9999').localeCompare(String(b.deadline_at||'9999'));return deadline||time(a).localeCompare(time(b));});}
function durationLabel(value){const minutes=Math.max(0,Number(value)||0);if(minutes<60)return `${minutes}分钟`;const hours=Math.floor(minutes/60),rest=minutes%60;return rest?`${hours}小时${rest}分钟`:`${hours}小时`;}
function formatDateTime(value){if(!value)return '-';const formatted=String(value).replace('T',' ');return formatted.length>=16?formatted.slice(5,16):formatted;}
function decorateQueueRow(row,tab){
 const status=row.current_status,progress={PENDING_REVIEW:['','新申或重申已提交，等待宿管审核。'],PENDING_EDIT:['','申请已退回，等待学生修改并重新提交。'],PENDING_ASSIGN:['',row.manual_reason==='OVERLOAD'?'暂无空闲人员，工单保留在自动候派队列，容量释放后继续匹配。':row.manual_reason==='DISPATCH_FAILED'?'本轮邀请均未接手。宿管可以人工调配本楼栋维修人员，也可以请求管理员协调。':'等待系统匹配可接单的维修人员。'],PENDING_MANUAL:[manualReason(row.manual_reason),'等待宿管协调并安排后续处理。'],PENDING_ACCEPT:['',`已指派${row.repairer_name?`：${row.repairer_name}`:''}，等待维修工确认。`],ACCEPTED:['','维修工已接单，正在处理。'],DELAYED:['',row.delay_pending?'待审核的延期申请；审核期间原维修期限继续有效。':'延期申请已批准，维修按新期限继续。'],REPAIRED:['','维修工已提交结果，等待学生确认。'],CONFIRMED:['','学生已确认维修完成。'],ARCHIVED:['','工单已确认并归档。'],CLOSED:['','工单已关闭。'],CANCELLED:['','工单已撤销。']};
 const lines=(row.deadline_items||[]).map(item=>[{text:`${item.deadline_type}等待时长：${durationLabel(item.elapsed_minutes)}`,tone:''},{text:`${item.deadline_type}截止时间：${formatDateTime(item.deadline_at)}`,tone:''},{text:item.time_status==='OVERDUE'?`${item.deadline_type}已逾期：${durationLabel(item.overdue_minutes)}`:item.time_status==='NEAR'?`${item.deadline_type}剩余时间：${durationLabel(item.remaining_minutes)}（临近）`:`${item.deadline_type}剩余时间：${durationLabel(item.remaining_minutes)}`,tone:item.time_status}]).flat();
 const queue=status==='PENDING_ASSIGN'?'assignment':status==='PENDING_MANUAL'?'manual':'';
 if(status==='PENDING_ASSIGN')lines.push({text:dispatchPriorityText(row)},{text:'首次入队：'+String(row.assignment_queued_at||row.queue_started_at||'—').replace('T',' ')});
 if(queue&&row[queue+'_reminder_at']){
  const label=queue==='assignment'?'候派':'协调',due=row[queue+'_wait_overdue'];
  lines.push({text:`${label}等待：${durationLabel(row[queue+'_wait_minutes'])}`},{text:`首次提醒：${formatDateTime(row[queue+'_reminder_at'])}`},{text:`${due?'已达提醒时点':'距提醒还有'} · ${durationLabel(row[queue+'_reminder_offset_minutes'])}`,tone:due?'NEAR':''});
 }
 if(['CONFIRMED','ARCHIVED'].includes(status)&&row.confirmed_at)lines.push({text:'确认完成时间：'+formatDateTime(row.confirmed_at),tone:''});
 if(!lines.length)lines.push({text:'暂无当前期限',tone:''});
 let [progressTitle,progressDetail]=progress[status]||['',''];
 if(tab==='PENDING_MANUAL'){
  const category=manualCategory(row);
  if(category==='AUDIT_OVERDUE')progressTitle=row.delay_pending?'延期审核逾期':'审核逾期';
  else if(category==='REPAIR_EXCEPTION'){progressTitle='维修超时';progressDetail='维修期限已到仍未完成，请联系维修工并记录协调情况。';}
  else if(['PENDING_ASSIGN','PENDING_MANUAL'].includes(status)){progressTitle=manualReason(row.manual_reason);progressDetail=row.dispatch_availability?`${row.dispatch_availability}。请记录协调情况或请求管理员调配。`:'请根据派单原因联系维修工、核查人员配置或请求管理员调配。';}
 }
 if(tab==='PENDING_ASSIGN'&&manualReasonMatches(row,'NO_MATCH')){
  progressTitle=manualReason(row.manual_reason);
  progressDetail=row.dispatch_availability||'当前楼栋没有符合工种要求的在岗维修人员。';
 }else if(tab==='PENDING_ASSIGN'&&['OVERLOAD','DISPATCH_FAILED'].includes(row.manual_reason))progressTitle=manualReason(row.manual_reason);
 else if(tab==='DELAY_PENDING'&&row.review_overdue)progressTitle='延期申请审核逾期';
 else if(tab==='IN_REPAIR'&&row.delay_pending)progressTitle=row.review_overdue?'延期申请审核逾期':'待审核的延期申请';
 const delayDescription=row.delay_supplement_pending?'等待维修工调整预计时长，宿管审核计时已暂停。':row.delay_pending?'宿管正在审核延期申请，维修工可继续维修或提交结果。':'延期已批准，请按新的维修截止时间处理。';
 if(status==='PENDING_MANUAL')progressDetail=row.delay_pending?delayDescription:(row.dispatch_availability?row.dispatch_availability+'。':'请核实人员安排并记录协调情况。');
 else if(row.delay_pending)progressDetail=delayDescription;
 else if(row.review_escalated)progressDetail='已升级，可由系统管理员代审。';
 else if(row.review_overdue)progressDetail='等待宿管处理，达到升级时限后管理员可代审。';
 return {...row,confirmed_score_label:row.score==null?'暂无评价':row.score+' 分',manual_category:manualCategory(row),manual_category_label:{DISPATCH_COORDINATION:'派单协调',REPAIR_EXCEPTION:'维修超时',AUDIT_OVERDUE:'审核逾期'}[manualCategory(row)],manual_reason_label:manualReason(row.manual_reason),delay_label:row.delay_pending?(row.review_overdue?'延期申请审核逾期':'待审核的延期申请'):row.delay_status&&delayLabels[row.delay_status],progress_title:progressTitle,progress_detail:progressDetail,deadline_lines:lines,status_label:['ARCHIVED','CONFIRMED'].includes(status)?'已确认':status==='CLOSED'?'已关闭':status==='CANCELLED'?'已撤销':repairStateLabels[status]||status};
}
export async function repairHistoryPage(){
 const filters=state.data.repairHistoryFilters||{};const query=new URLSearchParams(Object.entries(filters).filter(([,v])=>v));
 const [historyRows,catalog,buildings]=await Promise.all([api('/repair-history'+(query.size?'?'+query:'')),api('/repair-catalog'),api('/buildings').catch(()=>[])]);
 const rows=filters.workType?historyRows.filter(row=>String(row.work_type_id)===filters.workType):historyRows;
 const category=state.data.repairHistoryCategory||'CONFIRMED';
 const categories=[['CONFIRMED','已确认'],['CLOSED','已关闭'],['CANCELLED','已撤销']];
 const categoryCount=key=>rows.filter(row=>key==='CONFIRMED'?['CONFIRMED','ARCHIVED'].includes(row.current_status):row.current_status===key).length;
 const categoryTabs=`<nav class="repair-status-tabs repair-history-categories" aria-label="报修历史分类">${categories.map(([key,label])=>`<button type="button" class="secondary ${category===key?'active':''}" data-action="repair-history-category" data-id="${key}">${label}<span class="tab-count">${categoryCount(key)}</span></button>`).join('')}</nav>`;
 state.data.catalog=catalog;state.data.repairBuildings=buildings;const displayRows=rows.filter(row=>category==='CONFIRMED'?['CONFIRMED','ARCHIVED'].includes(row.current_status):row.current_status===category).map(row=>({...row,status_label:['CONFIRMED','ARCHIVED'].includes(row.current_status)?'已确认':repairStateLabels[row.current_status]||row.current_status,confirmed_at_label:formatDateTime(row.confirmed_at),confirmed_score_label:row.score==null?'暂无评价':row.score+' 分'}));
 state.data.repairHistory=displayRows;
 const historyActions=r=>button('详情','repair-detail',r.order_id)+(role()==='STUDENT'&&r.current_status==='CANCELLED'?button('沿用原工单编辑','repair-resubmit',r.order_id):'');
  const historyColumns=[['order_no','工单号'],['title','标题'],...(role()==='STUDENT'?[]:[['student_name','申请学生']]),...(role()==='REPAIRER'?[]:[['repairer_name','维修人员']]),['building_name','楼栋'],['room_no','房间'],['category_name','分类'],['status_label','状态'],...(role()==='REPAIRER'?[]:[['confirmed_score_label','评分']]),['confirmed_at_label','确认时间'],['completed_at','完工时间']];
  return `<section class="panel"><div class="toolbar"><h3>报修历史</h3><div class="actions">${role()==='DORM_MANAGER'?button('返回全楼报修','repair-history-back'):role()==='ADMIN'?button('返回全校报修','repair-history-back') :''}${role()==='STUDENT'?button('我的评价记录','repair-evaluations-open'):''}${button('批量导出','repair-export')}</div></div>${categoryTabs}${repairFilters(filters,'repair-history-filter-form')} ${selectableRowsTable(displayRows,historyColumns,historyActions,'order_id','repair-history')}</section>`;
}
function repairFilters(filters={},id='repair-filter-form'){const roleCode=role(),isAdmin=roleCode==='ADMIN',isManager=roleCode==='DORM_MANAGER',isRepairer=roleCode==='REPAIRER';const catalog=state.data.catalog||{},buildings=state.data.repairBuildings||[],rooms=(catalog.rooms||[]).filter(x=>!filters.building||String(x.building_id)===String(filters.building));const sel=(name,label,items,value)=>select(name,label,[['','全部'+label],...items.map(x=>[x.id,x.name])],value||'',false,false);const fields=[];fields.push(field('orderNo','工单号','search',filters.orderNo||'',false));if(isAdmin||isManager)fields.push(field('student','申请学生','search',filters.student||'',false));if(isAdmin)fields.push(sel('repairer','维修人员',catalog.repairers||[],filters.repairer));if(isAdmin||isManager||isRepairer)fields.push(sel('building','楼栋',buildings.map(x=>({id:x.building_id,name:x.building_name})),filters.building));if(isAdmin||isManager||isRepairer)fields.push(sel('room','房间',rooms.map(x=>({id:x.id,name:x.name})),filters.room));if(id==='repair-history-filter-form')fields.push(sel('workType','维修工种',catalog.workTypes||[],filters.workType));
 const categories=historyCategories(catalog,filters.workType);
 fields.push(sel('category','分类',categories,filters.category));if(isAdmin&&id==='repair-history-filter-form')fields.push(`<div class="field range-field date-range-field"><span>完成时间范围</span><div class="range-control"><input type="date" name="completedFrom" value="${esc(filters.completedFrom||'')}" aria-label="完成开始日期"><span aria-hidden="true">至</span><input type="date" name="completedTo" value="${esc(filters.completedTo||'')}" aria-label="完成结束日期"></div></div>`);return `<form id="${id}" class="filter-grid repair-filter-grid${id==='repair-history-filter-form'?' repair-history-filter-grid':''}">${fields.join('')}<div class="filter-actions"><button class="primary" type="submit">查询</button><button class="secondary" type="reset" data-filter-clear="${id}">清空</button></div></form>`;}
function historyCategories(catalog,workType){
 return (catalog.categories||[]).filter(item=>!workType||String(item.workTypeId)===workType);
}
export function cascadeRepairFilters(form,changed){
 if(changed==='workType'){
  const category=form.elements.category;
  const current=category.value;
  const options=historyCategories(state.data.catalog,form.elements.workType.value);
  category.replaceChildren(new Option('全部分类',''),...options.map(item=>new Option(item.name,String(item.id))));
  if(options.some(item=>String(item.id)===current))category.value=current;
  return;
 }
 if(!form.elements.building||!form.elements.room)return;const rooms=(state.data.catalog?.rooms||[]).filter(x=>!form.elements.building.value||String(x.building_id)===form.elements.building.value);const select=form.elements.room,current=select.value;select.replaceChildren(new Option('全部房间',''),...rooms.map(x=>new Option(x.name,String(x.id))));if(rooms.some(x=>String(x.id)===current))select.value=current;}
function actions(r){
 let result='';
 const add=(label,key)=>result+=button(label,`repair-${key}`,r.order_id);
 if(['ADMIN','DORM_MANAGER'].includes(role())&&['ACCEPTED','DELAYED'].includes(r.current_status)&&r.delay_status==='REJECTED')add('核实后开放延期申请','delay-retry');
 if(role()==='STUDENT'){
  if(['DRAFT','PENDING_EDIT'].includes(r.current_status)){add('编辑','edit');add('提交审核','submit');}
  if(r.current_status==='PENDING_REVIEW'&&r.rework_started_at)add('撤回重申','withdraw-rework');
  else if(['DRAFT','PENDING_EDIT','PENDING_REVIEW','PENDING_ASSIGN','PENDING_MANUAL'].includes(r.current_status)&&!r.dispatch_id)add('撤销','cancel');
  if(r.current_status==='REPAIRED'){add('确认完成','confirm');add('申请重修','rework');}
  if(r.current_status==='CANCELLED')add('沿用并编辑','resubmit');
   if(r.current_status==='CONFIRMED')add('评价','evaluate');
 }
 if(role()==='DORM_MANAGER'){
  if(r.current_status==='PENDING_REVIEW')add('审核','review');
  if(r.current_status==='PENDING_ASSIGN'){add('查看派单情况','queue-detail');if(r.manual_reason==='DISPATCH_FAILED')add('人工调配本楼栋维修工','dispatch');if(r.assignment_wait_overdue||r.manual_reason){add('记录协调情况','coordination');add('请求管理员调配','request-admin');}}
  if(r.delay_pending&&r._queueTab!=='PENDING_MANUAL')add('审核延期申请','delay-review');
  if(r.current_status==='PENDING_ACCEPT'&&r.time_status!=='OVERDUE')add('提醒接单','remind-accept');
 }
 if(role()==='ADMIN'&&r.current_status==='PENDING_REVIEW')add(r.review_escalated?'代为审核':'提醒宿管审核','review-escalation');
 if(role()==='ADMIN'&&r.delay_pending)add(r.review_escalated?'代审延期申请':'提醒宿管审核延期申请','review-escalation');
 if(['ADMIN','DORM_MANAGER'].includes(role())&&r.current_status==='PENDING_MANUAL'){
  add('记录协调情况','coordination');
   if(!r.delay_pending&&r.dispatch_available)add('人工派单','dispatch');
  if(role()==='DORM_MANAGER')add('请求管理员调配','request-admin');
 }
 if(['ADMIN','DORM_MANAGER'].includes(role())&&['ACCEPTED','DELAYED'].includes(r.current_status)&&r.manual_attention){add('记录跟进情况','coordination');if(!r.delay_pending)add('确认交接并改派','dispatch');if(role()==='DORM_MANAGER')add('请求管理员协调','request-admin');}
  if(r.current_status==='PENDING_ASSIGN'&&role()==='ADMIN'&&(['NO_MATCH','NO_CANDIDATE','OVERLOAD','DISPATCH_FAILED'].includes(r.manual_reason)||r.assignment_wait_overdue)){
  add('协调调配维修人员','dispatch');
 }
 if(role()==='ADMIN'&&r.current_status==='PENDING_ACCEPT'&&r.time_status!=='OVERDUE')add('提醒接单','remind-accept');
 if(role()==='REPAIRER'&&String(r.repairer_user_id)===String(state.user.id)){
  if(r.current_status==='PENDING_ACCEPT'){add('接单','accept');add('拒单','reject');}
  if(['ACCEPTED','DELAYED'].includes(r.current_status)){
    add('提交维修结果','result');
    if(!r.delay_pending)add('申请延期','delay');
    if(r.delay_supplement_pending)add('调整预计时长','delay-supplement');
   }
 }
 return result+button('详情','repair-detail',r.order_id);
}
function repairForm(row={}){
 const catalog=state.data.catalog||{},categories=catalog.categories||[],workTypes=catalog.workTypes||[];
 const selectedCategory=categories.find(c=>String(c.id)===String(row.category_id));
 const workTypeOptions=workTypes.map(w=>[w.id,w.name]);
 const existingPhotos=(row.files||[]).filter(file=>file.purpose==='FAULT');
 const existingPreview=existingPhotos.length?`<section class="existing-repair-photo-section"><h4>已保存的现场照片</h4><div class="photo-list" data-existing-repair-photos>${existingPhotos.map(file=>`<figure class="repair-existing-photo" data-existing-repair-file="${esc(file.file_id)}"><img alt="${esc(file.original_name||'现场照片')}"><figcaption>${esc(file.original_name||'现场照片')}</figcaption><button type="button" class="secondary" data-remove-existing-repair-photo>移除</button></figure>`).join('')}</div></section>`:'';
 return select('workTypeId','维修类型',workTypeOptions,selectedCategory?.workTypeId||'',false,false)+select('categoryId','故障分类',categories.map(c=>[c.id,c.name]),row.category_id)+field('title','报修标题','text',row.title||'')+field('description','故障位置与说明','textarea',row.description||'')+check('urgent','申请加急处理',Boolean(row.urgent))+photoField(false,'现场照片（可多选，最多8张）')+(existingPhotos.length?'<p class="muted">已保存的照片会保留，点击“移除”后再保存即可从工单中删除。新照片可多选。</p>':'')+existingPreview;
}
function bindRepairForm(dialog){const form=dialog.querySelector('form'),workType=form.elements.workTypeId,category=form.elements.categoryId;if(!workType||!category)return;const all=state.data.catalog?.categories||[];const refresh=()=>{const list=all.filter(c=>!workType.value||String(c.workTypeId)===String(workType.value));const current=category.value;category.innerHTML=list.map(c=>`<option value="${esc(c.id)}">${esc(c.name)}</option>`).join('');category.value=list.some(c=>String(c.id)===String(current))?current:(list[0]?String(list[0].id):'');};workType.onchange=refresh;refresh();}
async function showExistingRepairPhotos(dialog){
 const cards=dialog.querySelectorAll('[data-existing-repair-file]');
 for(const card of cards){
  const image=card.querySelector('img'),fileId=card.dataset.existingRepairFile;
  image.tabIndex=0;
  card.querySelector('[data-remove-existing-repair-photo]').onclick=()=>card.remove();
  try{const response=await fetch(`/api/v1/files/${encodeURIComponent(fileId)}`,{headers:{Authorization:`Bearer ${state.token}`}});if(!response.ok)throw new Error();image.src=URL.createObjectURL(await response.blob());}
  catch{const note=document.createElement('span');note.className='error';note.textContent='图片预览加载失败';card.append(note);}
 }
}
async function selectedRepairFileIds(form){
 const retained=[...form.querySelectorAll('[data-existing-repair-file]')].map(card=>Number(card.dataset.existingRepairFile));
 const selectedCount=form.elements.photos?.files?.length||0;
 if(retained.length+selectedCount>8)throw new Error('现场照片最多保留或上传8张，请先移除部分照片');
 return [...retained,...await upload(form)];
}
async function editRepairOrder(orderId,title,submitChoice=false){
 const detail=await api(`/repair-orders/${orderId}`),extra=submitChoice?select('next','保存方式',[['draft','保存草稿'],['submit','提交审核']]):'';
 const dialog=modal(title,repairForm(detail)+extra,async(data,form)=>{
  await put(`/repair-orders/${orderId}`,{...data,urgent:!!data.urgent,fileIds:await selectedRepairFileIds(form)});
  if(submitChoice&&data.next==='submit')await post(`/repair-orders/${orderId}/submit`);
 });
 bindRepairForm(dialog);await showExistingRepairPhotos(dialog);
}
export async function repairerStatsPage(){
 const stats=await api('/repairer-stats');state.data.repairerStats=stats;
 const cards=[['current','当前工单'],['history','历史工单'],['accepted','累计接单'],['completed','累计完工'],['rejected','拒单次数'],['acceptTimeout','接单超时'],['repairTimeout','超时未修好'],['delays','延期次数'],['reworks','重修工单'],['evaluations','收到评价'],['averageScore','平均评分']];
 const listSections=[['rejectRecords','拒单记录',[['order_no','工单号'],['title','标题'],['decision_reason','拒单原因'],['decided_at','时间']]],['acceptTimeoutRecords','接单超时记录',[['order_no','工单号'],['title','标题'],['accept_deadline','接单时限'],['decided_at','记录时间']]],['repairTimeoutRecords','超时未修好记录',[['order_no','工单号'],['title','标题'],['reason','原因'],['created_at','时间']]],['delayRecords','延期记录',[['order_no','工单号'],['reason','延期原因'],['original_deadline','原维修截止'],['expected_finish_at','预计完成'],['current_status','审核状态'],['review_reason','审核意见'],['created_at','时间']]],['reworkRecords','重修工单记录',[['order_no','工单号'],['title','标题'],['current_status','状态'],['created_at','时间']]],['evaluationRecords','学生评价',[['order_no','工单号'],['title','标题'],['score','评分'],['comment','评价'],['created_at','时间']]]];
 return `<section class="panel"><div class="toolbar"><h3>维修记录统计</h3><div class="actions">${button('刷新','repairer-stats-open')}${button('导出个人维修记录','repairer-stats-export')}</div></div><section class="grid">${cards.map(([key,label])=>`<div class="stat"><span class="muted">${label}</span><strong>${esc(stats[key]??0)}</strong></div>`).join('')}</section></section>`;
}
export async function serviceScorePage(){
 const isAdmin=role()==='ADMIN',team=state.data.scoreTeam||(isAdmin?'REPAIRER':role()),sort=state.data.scoreSort||'NET',days=state.data.scoreDays||'30',personId=state.data.scorePerson||'';
 const params=new URLSearchParams({roleCode:team,sort,days});if(personId)params.set('userId',personId);
 const data=await api(`/repair-service-scores?${params}`);state.data.serviceScores=data;
 const people=data.people||[],entries=data.entries||[];
 const summary=`<div class="grid">${[['净积分',people.reduce((n,p)=>n+Number(p.net_score||0),0)],['加分',people.reduce((n,p)=>n+Number(p.earned||0),0)],['扣分',people.reduce((n,p)=>n+Number(p.deducted||0),0)]].map(([label,value])=>`<div class="stat"><span class="muted">${label}</span><strong>${value}</strong></div>`).join('')}</div>`;
 const activeButton=(label,action,key,selected)=>button(label,action,key,selected?'aria-pressed="true"':'').replace('class="secondary"',`class="secondary${selected?' active':''}"`);
 const controls=`<div class="toolbar">${isAdmin?`<div class="actions">${[['REPAIRER','维修工'],['DORM_MANAGER','宿管']].map(([key,label])=>activeButton(label,'score-team',key,team===key)).join('')}</div>`:''}<div class="actions">${[['NET','净积分排序'],['EARNED','加分排序'],['DEDUCTED','扣分排序']].map(([key,label])=>activeButton(label,'score-sort',key,sort===key)).join('')}${[['30','近30天'],['90','近90天'],['0','全部时间']].map(([key,label])=>activeButton(label,'score-days',key,days===key)).join('')}${personId?button('全部人员明细','score-all'):''}${isAdmin?button('登记积分变动','score-record-open'):''}</div></div>`;
 const personTable=table(people.map((p,index)=>({...p,rank:index+1,net_score_label:`${p.net_score} 分`,earned_label:`+${p.earned}`,deducted_label:`-${p.deducted}`})),[['rank','名次'],['name','人员'],['scope','管辖楼栋/服务楼栋'],['net_score_label','净积分'],['earned_label','加分'],['deducted_label','扣分']],isAdmin?p=>button('查看明细','score-person',p.user_id):null,'user_id');
 const detailTitle=personId?(people.find(p=>String(p.user_id)===String(personId))?.name||'个人'):'全部人员';
 const policy=team==='REPAIRER'?'<details class="score-policy" open><summary>维修工积分规则</summary><p><strong>+1 完工确认：</strong>每张工单由学生确认，或学生确认期限届满后由系统自动确认，记一次 +1。</p><p><strong>-1 异常核实：</strong>拒单或接单超时经系统管理员核实确无正当理由后，按对应事项登记 -1。合理拒绝、原因不清或通知送达无法确认，不扣分。</p><p>每条积分记录只能是 +1 或 -1。积分只作记录与展示，不参与派单、人员选择、工单排序、容量、绩效或薪资。</p></details>':'<details class="score-policy" open><summary>宿管审核积分规则</summary><p><strong>+1 按期审核：</strong>宿管在配置的审核时限内完成一项新申、重申或延期审核，系统记 +1；通过和退回都算完成审核，每项最多一次。</p><p><strong>-1 逾期核实：</strong>审核超过截止时间后，系统管理员核对审核记录、值班和请假情况，确认没有合理原因，才可登记 -1。逾期本身不自动扣分；请假、系统故障等已核实原因不扣分。</p><p>系统管理员不获得宿管审核积分。每条积分记录只能是 +1 或 -1；积分只作记录与展示，不参与工单处理和分配。</p></details>';
 return `<section class="panel"><div class="toolbar"><h3>${team==='REPAIRER'?'维修工服务积分':'宿管审核积分'}</h3><span class="muted">积分不参与派单、工单排序或容量计算</span></div>${policy}${controls}${summary}<h3>积分榜</h3>${personTable}<h3>${esc(detailTitle)}积分明细</h3>${table(entries,[['user_name','人员'],['points','变动'],['event_type','事项'],['reference_label','关联工单'],['reason','核查依据'],['verifier_name','登记人'],['created_at','时间']])}</section>`;
}
export async function repairerRecordPage(){const stats=await api('/repairer-stats');state.data.repairerStats=stats;const pages={repairerRejects:['rejectRecords','拒单记录',[['order_no','工单号'],['title','标题'],['decision_reason','拒单原因'],['decided_at','时间']]],repairerAcceptTimeouts:['acceptTimeoutRecords','接单超时记录',[['order_no','工单号'],['title','标题'],['accept_deadline','接单时限'],['decided_at','记录时间']]],repairerRepairTimeouts:['repairTimeoutRecords','超时未修好记录',[['order_no','工单号'],['title','标题'],['reason','原因'],['created_at','时间']]],repairerDelays:['delayRecords','延期记录',[['order_no','工单号'],['reason','延期原因'],['original_deadline','原维修截止'],['expected_finish_at','预计完成'],['current_status','审核状态'],['review_reason','审核意见'],['created_at','时间']]],repairerReworks:['reworkRecords','重修工单记录',[['order_no','工单号'],['title','标题'],['current_status','状态'],['created_at','时间']]]};const[key,title,columns]=pages[state.page]||pages.repairerRejects,filters=state.data.repairerRecordFilters?.[state.page]||{},rows=(stats[key]||[]).filter(row=>(!filters.orderNo||String(row.order_no||'').includes(filters.orderNo))&&(!filters.title||String(row.title||'').includes(filters.title)));return `<section class="panel"><div class="toolbar"><h3>${title}</h3>${button('维修记录统计','repairer-stats-open')}</div><form id="repairer-record-filter-form" class="filter-grid">${field('orderNo','工单号','search',filters.orderNo||'',false)}${field('title','标题','search',filters.title||'',false)}<div class="filter-actions"><button class="primary" type="submit">查询</button><button class="secondary" type="reset" data-filter-clear="repairer-record-filter-form">清空</button></div></form>${table(rows,columns,row=>button('查看工单','repair-detail',row.order_id),'order_id')}</section>`;}
export async function repairAction(action,id){
 const row=(state.data.repairs||[]).find(r=>String(r.order_id)===id)||(state.data.repairHistory||[]).find(r=>String(r.order_id)===id);
 if(action==='repair-history-category'){state.data.repairHistoryCategory=id;state.data.bulkSelections??={};state.data.bulkSelections['repair-history']=[];state.data.tablePages??={};state.data.tablePages['repair-history']=1;await render();return;}
 if(action==='repair-status'){const filters={...(state.data.repairFilters||{}),status:id||'ALL',auditItem:'',repairKind:'',assignmentCondition:'',manualCategory:'',manualReason:'',delayStatus:'',urgency:'',timeStatus:'',sortBy:''};state.data.repairFilters=filters;state.data.reuseRepairRows=true;await render();return;}
 if(action==='repair-manual-category'){const filters={...(state.data.repairFilters||{}),status:'PENDING_MANUAL',manualCategory:id==='ALL'?'':id,manualReason:''};state.data.repairFilters=filters;state.data.reuseRepairRows=true;await render();return;}
 if(action==='repair-coordination'){modal('记录协调情况',field('note','联系或协调记录','textarea',''),d=>{if(!d.note.trim())throw new Error('请填写协调情况');return post(`/repair-orders/${id}/coordination`,{note:d.note.trim()});},'保存记录');return;}
 if(action==='repair-request-admin'){modal('请求系统管理员调配',`<p>${esc(row?.order_no||'')}</p><p>将向负责该楼栋范围的系统管理员发送调配请求，说明当前原因“${esc(['ACCEPTED','DELAYED'].includes(row?.current_status)?'维修超时':manualReason(row?.manual_reason))}”。请求会与工单关联并留存记录。</p>`,()=>post(`/repair-orders/${id}/request-admin-dispatch`),'发送请求');return;}
 if(action==='repair-remind-accept'){await post(`/repair-orders/${id}/remind-accept`);await render();notify('已提醒维修工确认接单');return;}
 if(action==='repair-review-escalation'){
  if(role()==='ADMIN'&&row?.review_escalated){await repairAction(row.delay_pending?'repair-delay-review':'repair-review',id);return;}
  await post(`/repair-orders/${id}/remind-manager-review`);await render();notify('已提醒宿管审核');return;
 }
 if(action==='repair-queue-detail'){modal('自动候派情况',`<dl class="detail-grid">${[['工单编号',row?.order_no],['当前原因',manualReason(row?.manual_reason||'OVERLOAD')],['候派等待',durationLabel(row?.assignment_wait_minutes)],['派单失败次数',Number(row?.dispatch_failure_count||0)],['匹配人员',row?.dispatch_availability],['派单顺序','申急优先。普通单依次处理重新候派、候派超时、重申、新申，同组按首次候派时间排序。']].map(([label,value])=>`<div><dt>${esc(label)}</dt><dd>${esc(value??'-')}</dd></div>`).join('')}</dl><p class="muted">待派单工单保留在候派队列。系统只自动邀请本轮尚未尝试的人员。多次派单失败后，宿管可以选择本楼栋当前有容量的合格维修人员再次发送邀请；本楼栋暂时无法安排时，可请求系统管理员协调。</p>`,null);return;}
 if(action==='repair-history-open'){state.page='repairHistory';await render();return;}
 if(action==='repairer-stats-open'){state.page='repairerStats';await render();return;}
 if(action==='score-team'){state.data.scoreTeam=id;state.data.scorePerson='';await render();return;}
 if(action==='score-sort'){state.data.scoreSort=id;await render();return;}
 if(action==='score-days'){state.data.scoreDays=id;state.data.scorePerson='';await render();return;}
 if(action==='score-person'){state.data.scorePerson=id;await render();return;}
 if(action==='score-all'){state.data.scorePerson='';await render();return;}
 if(action==='score-record-open'){
  if(role()!=='ADMIN')throw new Error('只有系统管理员可以登记积分变动');
  const team=state.data.scoreTeam||'REPAIRER',buildForm=(members,events,selectedEvent)=>select('roleCode','人员类别',[['REPAIRER','维修工'],['DORM_MANAGER','宿管']],team)+select('userId','人员',members.map(p=>[p.user_id,`${p.name} · ${p.scope||'未设置楼栋'}`]))+select('eventCode','核查事项',events.map(e=>[e.eventCode,`${e.eventType}（${e.points>0?'+':''}${e.points}）`]),selectedEvent?.eventCode||'')+field('pointsDisplay','本次变动','text',selectedEvent?`${selectedEvent.points>0?'+':''}${selectedEvent.points} 分`:'',false,'readonly')+field('referenceLabel','关联工单号','text','',true)+field('reason','核查依据','textarea','',true);
  const events=state.data.serviceScores?.manualEvents||[],selectedEvent=events[0],members=state.data.serviceScores?.people||[],dialog=modal('登记已核实的积分变动',buildForm(members,events,selectedEvent)+`<p class="muted" data-score-rule>${esc(selectedEvent?.rule||'')}</p>`,async d=>{const event=(state.data.serviceScores?.manualEvents||[]).find(x=>x.eventCode===d.eventCode);if(!event)throw new Error('请选择有效的积分事项');await post('/repair-service-scores',{roleCode:d.roleCode,userId:Number(d.userId),eventCode:d.eventCode,referenceLabel:d.referenceLabel.trim(),reason:d.reason.trim()});state.data.scorePerson=d.userId;await render();return '核查后的积分变动已登记';},'登记变动');
  const updateEvent=()=>{const current=(state.data.serviceScores?.manualEvents||[]).find(x=>x.eventCode===dialog.querySelector('[name="eventCode"]').value);dialog.querySelector('[name="pointsDisplay"]').value=current?`${current.points>0?'+':''}${current.points} 分`:'';dialog.querySelector('[data-score-rule]').textContent=current?.rule||'';};
  dialog.querySelector('[name="eventCode"]').addEventListener('change',updateEvent);
  dialog.querySelector('[name="roleCode"]').addEventListener('change',async event=>{state.data.scoreTeam=event.target.value;state.data.scorePerson='';const refreshed=await api(`/repair-service-scores?roleCode=${event.target.value}&sort=${state.data.scoreSort||'NET'}&days=${state.data.scoreDays||'30'}`);state.data.serviceScores=refreshed;const userSelect=dialog.querySelector('[name="userId"]'),eventSelect=dialog.querySelector('[name="eventCode"]');userSelect.innerHTML=refreshed.people.map(p=>`<option value="${esc(p.user_id)}">${esc(p.name)} · ${esc(p.scope||'未设置楼栋')}</option>`).join('');eventSelect.innerHTML=refreshed.manualEvents.map(x=>`<option value="${esc(x.eventCode)}">${esc(x.eventType)}（${x.points>0?'+':''}${x.points}）</option>`).join('');updateEvent();});
  return;
 }
 if(action==='repairer-stats-export'){download('personal-repair-stats.json',state.data.repairerStats||{});return;}
 if(action==='repair-evaluations-open'){const rows=await api('/repair-evaluations');modal('我的评价记录',rows.length?table(rows,[['order_no','工单号'],['title','标题'],['score','评分'],['comment','评价内容'],['created_at','时间']]):'<p class="muted">暂无评价记录</p>',null);return;}
 if(action==='repair-export'){const type=state.page==='repairHistory'?'repair-history':'repairs',rows=state.page==='repairHistory'?state.data.repairHistory:state.data.repairs,chosen=selectedRows(type,rows||[],'order_id');download('报修记录.json',await Promise.all(chosen.map(r=>api(`/repair-orders/${r.order_id}`))));return;}
 if(action==='repair-create'){
  const homes=await api('/accommodations/current');if(!homes.length)throw new Error('尚未分配宿舍，请联系管理员');
  const phone=state.data.catalog?.dutyPhone;
  const contact=phone?`<p class="tip-bar">紧急情况请先联系值班人员 <a href="tel:${esc(phone)}">${esc(phone)}</a>，再提交工单。</p>`:'';
   const dialog=modal('新建报修',contact+`<p>${esc(homes[0].building_name)} ${esc(homes[0].room_no)} / ${esc(homes[0].bed_no)}</p>`+repairForm()+check('submitNow','保存后提交审核',true),async(d,f)=>{const created=await post('/repair-orders',{...d,urgent:!!d.urgent,fileIds:await selectedRepairFileIds(f)});if(d.submitNow)await post(`/repair-orders/${created.orderId}/submit`);});bindRepairForm(dialog);return;
 }
  if(action==='repair-edit'){await editRepairOrder(id,'编辑报修');return;}
 if(['repair-submit','repair-retry'].includes(action)){await post(`/repair-orders/${id}/${action.slice(7)}`);await render();notify('操作成功');return;}
 if(action==='repair-resubmit'){
   await editRepairOrder(id,'沿用原工单编辑',true);
  return;
 }
 if(action==='repair-confirm'){const formHtml=select('score','服务评价（可选）',[[5,'5 分'],[4,'4 分'],[3,'3 分'],[2,'2 分'],[1,'1 分']],5,false,false)+field('comment','文字评价（可不填）','textarea','',false);modal('确认维修完成',`<p>${esc(row?.title||'')}</p>${formHtml}<p class="muted">文字评价仅学生本人、宿管和系统管理员可查看，维修人员看不到单条评价。</p>`,d=>post(`/repair-orders/${id}/confirm`,{score:Number(d.score),comment:d.comment}),'确认完成');return;}
 if(action==='repair-cancel'){modal('撤销报修',`<p>${esc(row?.title||'')}</p>`,()=>post(`/repair-orders/${id}/cancel`),'确认');return;}
 if(action==='repair-review'){
  const detail=await api(`/repair-orders/${id}`),request=detail.reworkRequests?.find(item=>item.request_status==='PENDING'),rework=Boolean(request),lastResult=detail.resultHistory?.at(-1);
  const summary=`<div class="repair-review-summary"><div class="repair-class-tags"><span class="tag ${Number(detail.urgent)===1?'tag-danger':'tag-neutral'}">${Number(detail.urgent)===1?'申急':'普通'}</span><span class="tag ${rework?'tag-warning':'tag-neutral'}">${rework?'重申':'新申'}</span></div><dl class="detail-grid">${[['报修标题',detail.title],['故障位置与说明',detail.description],['申请人',detail.student_name],['报修位置',[detail.building_name,detail.room_no].filter(Boolean).join(' · ')],['维修类型',detail.work_type_name],['故障分类',detail.category_name]].map(([label,value])=>`<div><dt>${label}</dt><dd>${esc(value||'—')}</dd></div>`).join('')}</dl>${rework?'':'<h4>报修问题现场</h4><div class="photo-list review-request-photos"></div>'}<p>审核截止：${esc(detail.deadline_items?.find(item=>item.deadline_type==='审核')?.deadline_at||'-')}</p>${rework?`<section><h4>上次维修结果</h4><p>${esc(lastResult?.result_text||'暂无历史维修结果')}</p><p>上次维修人员：${esc(lastResult?.repairer_name||'暂无记录')}</p><details><summary>上次完工现场 · ${lastResult?.photos?.length||0} 张</summary><div class="photo-list review-result-photos"></div></details><h4>本次重申原因</h4><p>${esc(request?.reason||'-')}</p><details><summary>本次重申问题现场 · ${request?.photos?.length||0} 张</summary><div class="photo-list review-request-photos"></div></details><p class="muted">可在审核时直接指派维修人员。发送邀请后由维修人员确认接单。</p></section>`:'<p class="muted">普通工单通过后自动候派。加急工单可指定维修人员。</p>'}</div>`;
  const candidates=await api(`/repair-orders/${id}/candidates`);
  const choices=[['true','通过'],['false',rework?'驳回重申':'退回修改']];
  const workerOptions=[['','进入自动候派'],...candidates.map(worker=>[worker.repairer_user_id,`${worker.real_name} · 在办 ${worker.active_orders}${worker.max_active_orders?'/'+worker.max_active_orders:''} · ${worker.evaluation_count?`学生评分 ${worker.average_score}（${worker.evaluation_count} 条）`:'暂无评价'}`])];
  const previousWorker=lastResult?.repairer_user_id;
  const defaultWorker=rework&&candidates.some(worker=>String(worker.repairer_user_id)===String(previousWorker))?previousWorker:'';
  const dialog=modal(rework?'重申审核':'报修审核',summary+select('pass','审核结论',choices)+check('urgent','标记为申急',!!detail.urgent)+select('repairerUserId','直接指派维修人员',workerOptions,defaultWorker,false,false)+field('reason','审核意见','textarea','',false),d=>{const pass=d.pass==='true';if(!pass&&!d.reason.trim())throw new Error('请填写审核原因');return post(`/repair-orders/${id}/review`,{requestId:request?.request_id,reason:d.reason.trim(),pass,urgent:!!d.urgent,repairerUserId:d.repairerUserId||null});},'提交审核');
  const form=dialog.querySelector('form');
  const sync=()=>{const pass=form.elements.pass.value==='true';const worker=form.elements.repairerUserId;worker.disabled=!pass||!(rework||form.elements.urgent.checked);worker.closest('label').hidden=worker.disabled;form.elements.reason.required=!pass;};
  form.addEventListener('change',sync);sync();
  if(rework)await photos(dialog,lastResult?.photos||[],'.review-result-photos');
  await photos(dialog,rework?(request?.photos||[]):detail.files.filter(file=>file.purpose==='FAULT'),'.review-request-photos');return;
 }
 if(action==='repair-dispatch'){
  const handover=['ACCEPTED','DELAYED'].includes(row?.current_status);
  const managerFailedDispatch=role()==='DORM_MANAGER'&&row?.current_status==='PENDING_ASSIGN'&&row?.manual_reason==='DISPATCH_FAILED';
  const candidates=await api(`/repair-orders/${id}/candidates`);
  if(!candidates.length){
   if(handover&&role()==='DORM_MANAGER'){
    modal('本楼栋暂无可接替的维修工','<p>可请求管理员协调其他楼栋的维修工接手。</p>',()=>post(`/repair-orders/${id}/request-admin-dispatch`),'请求管理员协调');
    return;
   }
   if(managerFailedDispatch){
    modal('本楼栋暂无可调配维修人员','<p>当前本楼栋没有同时满足工种、在岗和接单容量要求的维修人员。</p><p>可以等待容量释放后再选择本楼栋维修人员，或请求系统管理员协调。</p>',null);
    return;
   }
   modal('暂时无法协调调配','<p>当前没有同时满足工种、在岗和接单容量条件的维修人员。</p><p class="muted">暂无空闲人员时等待容量释放；暂无匹配人员时请先在人员配置中调整负责楼栋或工种。配置保存后系统会自动重新检查候派队列。</p>',null);
   return;
  }
  const count=value=>Number(value)||0;
  const candidateText=w=>{const load=`在办 ${count(w.active_orders)}${w.max_active_orders?`/${count(w.max_active_orders)}`:''}`,stats=`维修中 ${count(w.in_repair_orders)} · 待确认 ${count(w.pending_confirm_orders)} · 延期 ${count(w.delayed_orders)}`,rating=count(w.evaluation_count)?`${count(w.average_score).toFixed(1)} 分（${count(w.evaluation_count)} 条）`:'暂无评分';return `${load} · ${stats} · 评分 ${rating}`;};
  const hint='<p class="muted">已按在办工单从少到多排列；在办为待接单、维修中与延期工单合计，评分取该维修人员历史学生评价平均分。</p>';
  modal(handover?'确认交接并改派':managerFailedDispatch?'人工调配本楼栋维修人员':'人工指派（维修工确认后开始处理）',select('repairerUserId','维修人员',candidates.map(w=>[w.repairer_user_id,`${w.real_name} · ${candidateText(w)}`] ))+hint+(handover?field('note','交接说明','textarea'):''),d=>post(`/repair-orders/${id}/dispatch`,d),'发送接单邀请');
  return;
 }
 if(action==='repair-accept'){await post(`/repair-orders/${id}/decision`,{accept:true});await render();notify('已接单');return;}
 if(action==='repair-reject'){modal('拒绝维修任务',field('reason','拒单原因','textarea'),d=>{if(!d.reason.trim())throw new Error('请填写拒单原因');return post(`/repair-orders/${id}/decision`,{accept:false,reason:d.reason.trim()});},'确认拒单');return;}
 if(action==='repair-result'){modal('提交维修结果',field('result','维修结果','textarea')+photoField(true),async(d,f)=>post(`/repair-orders/${id}/result`,{...d,fileIds:await upload(f)}),'提交结果');return;}
 if(action==='repair-delay-retry'){
  modal('允许再次申请延期','<p>与维修工核实新情况后，可开放本轮维修的延期申请。</p>',()=>post(`/repair-orders/${id}/delay-retry`),'已核实，开放申请');
  return;
 }
 if(action==='repair-delay-supplement'){
  const detail=await api(`/repair-orders/${id}`);
  const request=detail.delays.find(item=>item.current_status==='PENDING');
  if(!request)throw new Error('这条延期申请已处理，请刷新工单。');
  const info=`<p>原申请时长为 ${esc(request.requested_minutes)} 个工作分钟。</p><p>调整原因：${esc(request.supplement_reason||request.review_reason)}</p><p>补充截止：${esc(formatDateTime(request.supplement_deadline))}</p>`;
  modal('调整预计维修时长',info+field('requestedMinutes','预计还需要多少工作分钟','number',request.requested_minutes),d=>{
   const minutes=Number(d.requestedMinutes);
   if(!Number.isInteger(minutes)||minutes<1)throw new Error('请输入大于 0 的整数分钟数');
   return post(`/repair-orders/${id}/delay-supplement`,{requestedMinutes:minutes});
  },'提交补充');
  return;
 }
 if(action==='repair-delay'){modal('申请延长维修时间',`<p>当前维修截止：${esc(row?.repair_deadline||'未设置')}</p><p class="muted">请填写维修还需要多长时间。宿管批准后，系统从批准时刻按工作时段计算新的维修截止时间。</p>`+field('reason','延期原因','textarea')+field('requestedMinutes','预计还需要多少分钟','number','',true)+photoField(true),async(d,f)=>{const requestedMinutes=Number(d.requestedMinutes);if(!Number.isInteger(requestedMinutes)||requestedMinutes<1)throw new Error('请输入大于0的整数分钟数');return post(`/repair-orders/${id}/delay`,{reason:d.reason,requestedMinutes,fileIds:await upload(f)});},'提交延期申请');return;}
 if(action==='repair-delay-review'){
  const detail=await api(`/repair-orders/${id}`),delay=detail.delays.find(item=>item.current_status==='PENDING');if(!delay)throw new Error('没有待审核的延期申请');
  const approvalAllowed=Boolean(detail.delay_approval_allowed),originalExpired=detail.manual_reason==='REPAIR_TIMEOUT'||!detail.repair_deadline||new Date(String(detail.repair_deadline).replace(' ','T'))<=new Date();
  const reviewDeadline=(detail.deadline_items||[]).find(item=>item.deadline_type==='延期申请审核');
  const decision=[];
  if(approvalAllowed)decision.push(['true','批准延期']);
  decision.push(['false','驳回申请']);
  if(!delay.result_id&&!Number(delay.supplement_count))decision.push(['update','退回补充预计时长']);
  const explanation=delay.result_id?'维修工已提交结果，本次审核将确定完工记录。':detail.delay_supplement_pending?'等待维修工补充预计时长，审核计时已暂停。':'批准后从当前时刻起，按工作时段计算新的维修截止。';
  const body=`<div class="repair-review-summary"><h3>${esc(detail.title)}</h3><p>${esc(detail.description)}</p><h4>延期申请</h4><p>申请人：${esc(delay.repairer_name||'原维修人员')}</p><p>申请原因：${esc(delay.reason)}</p><p>预计还需：${esc(delay.requested_minutes||'未填写')} 分钟（按工作时段）</p><p>申请提交时间：${esc(formatDateTime(delay.created_at))}</p><p>原维修截止时间：${esc(delay.original_deadline||detail.repair_deadline||'-')}</p><p>审核截止时间：${esc(reviewDeadline?.deadline_at||'-')}</p><p class="${approvalAllowed?'muted':'error'}">${esc(explanation)}</p></div><div class="photo-list"></div>`;
  const dialog=modal('审核延期申请',body+select('decision','处理方式',decision)+field('reason','审核意见 / 不通过原因','textarea','',false),d=>{const requestUpdate=d.decision==='update',pass=d.decision==='true';if((!pass||requestUpdate)&&!d.reason.trim())throw new Error('请填写处理说明');return post(`/repair-orders/${id}/delay-review`,{requestUpdate,pass,reason:d.reason.trim()});},'提交处理');
  const requestFiles=(detail.delayFiles||[]).filter(file=>file.request_id===delay.request_id);
  await photos(dialog,requestFiles.length?requestFiles:detail.delays.length===1?detail.files.filter(file=>file.purpose==='DELAY'):[]);return;
 }
 if(action==='repair-evaluate'){modal('维修评价',select('score','服务评价',[[5,'5 分'],[4,'4 分'],[3,'3 分'],[2,'2 分'],[1,'1 分']])+field('comment','文字评价（可不填）','textarea','',false)+`<p class="muted">文字评价仅学生本人、宿管和系统管理员可查看，维修人员看不到单条评价。</p>`,d=>post(`/repair-orders/${id}/evaluation`,{...d,comment:d.comment.trim()}),'提交评价');return;}
 if(action==='repair-withdraw-rework'){
  const detail=await api(`/repair-orders/${id}`);
  const pending=detail.reworkRequests.find(item=>item.request_status==='PENDING');
  if(!pending)throw new Error('该申请已处理，请刷新工单。');
  modal('撤回重申', '<p>撤回后回到待学生确认，可沿用申请原因和照片修改后重新提交。</p>',()=>post(`/repair-orders/${id}/rework/${pending.request_id}/withdraw`),'撤回重申');
  return;
 }
 if(action==='repair-rework'){
  const detail=await api(`/repair-orders/${id}`);
  const last=detail.reworkRequests.at(-1);
  const previous=['WITHDRAWN','REJECTED'].includes(last?.request_status)?last:null;
  const saved=(previous?.photos||[]).map(file=>`<figure data-existing-repair-file="${esc(file.file_id)}"><img alt="${esc(file.original_name)}"><button type="button" data-remove-existing-repair-photo>移除</button></figure>`).join('');
  const dialog=modal('申请重修',field('reason','未解决的问题','textarea',previous?.reason||'')+photoField()+`<div class="photo-list">${saved}</div>`,async(d,f)=>post(`/repair-orders/${id}/rework`,{...d,fileIds:await selectedRepairFileIds(f)}),'提交重修审核');
  await showExistingRepairPhotos(dialog);return;
 }
 if(action==='repair-detail'){
  const d=await api(`/repair-orders/${id}`);
  const manager=['ADMIN','DORM_MANAGER'].includes(role());
  const groups=[];
  const entry=item=>{
    let gallery='';
    if(item.files?.length){
      const index=groups.push(item.files)-1;
      gallery=`<details class="round-photos" data-photo-group="${index}"><summary>查看现场照片（${item.files.length} 张）</summary><div class="photo-list group-${index}"></div></details>`;
    }
    const fields=item.fields||[{label:'照片用途',value:item.title},{label:'来源说明',value:item.note}];
    return `<article class="round-entry"><dl class="record-fields">${fields.map(f=>`<div><dt>${esc(f.label)}</dt><dd>${esc(f.value)}</dd></div>`).join('')}</dl>${manager&&item.callId?`<button type="button" class="call-link" data-call-id="${esc(item.callId)}">编辑</button>`:''}${gallery}</article>`;
  };
  const identity=`<header class="repair-identity"><small>${esc(d.order_no)}</small><h3>${esc(d.title)}</h3><div class="repair-class-tags"><span class="tag tag-info">${esc(repairStateLabels[d.current_status]||'已记录')}</span><span class="tag ${d.urgent?'tag-danger':'tag-neutral'}">${d.urgent?'申急':'普通'}</span><span class="tag tag-neutral">${d.rework?'重申':'新申'}</span></div><dl>${[['申请人',d.student_name],['报修位置',[d.building_name,d.room_no].filter(Boolean).join(' · ')],['维修类型',d.work_type_name],['故障分类',d.category_name],...(d.manual_attention&&d.manual_reason?[['跟进原因',manualReason(d.manual_reason)]]:[])].map(([name,value])=>`<div><dt>${name}</dt><dd>${esc(value||'—')}</dd></div>`).join('')}</dl></header>`;
  const history=repairHistoryForDisplay(d);
  const rounds=history.rounds.map((round,index)=>`<details class="repair-round" ${index===history.rounds.length-1?'open':''}><summary><strong>第 ${round.number} 轮维修</strong><span>${esc(round.label)}</span></summary><div class="round-sections">${Object.entries(round.sections).map(([name,items])=>`<section class="${name==='紧急来电'?'call-section':''}"><h4>${esc(name)}</h4><div>${manager&&name==='紧急来电'?'<button type="button" class="call-link" data-new-call>登记</button>' :''}${items.length?items.map(entry).join(''):`<small class="${name==='紧急来电'?'call-empty':''}">暂无${esc(name)}${name==='紧急来电'&&!manager?'（由宿管或管理员登记）':''}</small>`}</div></section>`).join('')}</div></details>`).join('');
  const legacy=history.legacyEvidence.map(entry).join('');
  const hidden=role()==='REPAIRER';
  const archiveLabels={STUDENT_CANCELLED:'学生撤销',EVALUATED:'学生已评价',AUTO_CONFIRMED:'验收期限已到，系统自动确认',EVALUATION_DEFAULTED:'评价期限已到，系统默认评价',EDIT_EXPIRED:'超过修改期限'};
  const evaluation=`<section class="repair-detail-section"><h3>学生验收</h3><p>${d.confirmed_at?'确认时间：'+esc(formatDateTime(d.confirmed_at)):'暂无确认记录'}</p><p>学生评分：${hidden?'已隐藏':d.score==null?'暂无评分':esc(d.score)+' 分'}</p><p>文字评价：${hidden?'已隐藏':esc(d.comment||(d.score==null?'暂无评价':'未填写'))}</p>${d.archive_reason?`<p>归档原因：${esc(archiveLabels[d.archive_reason]||'历史归档')}</p>`:''}</section>`;
  const dialog=modal('工单详情',`<div class="repair-dossier">${identity}${rounds}${legacy}${evaluation}</div>`,null);
  groups.forEach((files,index)=>{
    const group=dialog.querySelector(`[data-photo-group="${index}"]`);
    group.addEventListener('toggle',()=>{
      if(!group.open||group.dataset.loaded)return;
      group.dataset.loaded='true';
      photos(dialog,files,`.group-${index}`).catch(error=>{group.querySelector('.photo-list').textContent=error.message;delete group.dataset.loaded;});
    });
  });
  function openCallForm(callId, call) {
    const received=String(call?.received_at||'').replace(' ','T');
    const form=field('receivedAt','来电时间','datetime-local',received,true,'step="1"')
      +field('responder','响应人','text',call?.responder||'',true,'maxlength="80"')
      +field('situation','情况与处置','textarea',call?.situation||'',true,'maxlength="500"');
    const path=`/repair-orders/${id}/emergency-call`;
    modal(callId?'编辑紧急来电':'登记紧急来电',form,async data=>{
      if(callId) await put(`${path}/${callId}`,data);
      else await post(path,data);
      dialog.close();
      await repairAction('repair-detail',id);
      return '来电记录已保存';
    },'保存',true);
  }
  for(const button of dialog.querySelectorAll('[data-new-call]')){
    button.onclick=()=>openCallForm();
  }
  for(const editButton of dialog.querySelectorAll('[data-call-id]')){
    const callId=editButton.dataset.callId;
    const call=d.emergencyCalls.find(item=>String(item.call_id ?? item.callId)===callId);
    editButton.onclick=()=>openCallForm(callId,call);
  }
  return;
 }
}



