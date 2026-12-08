const { request, getSession, showError } = require('../../utils/request');
const { statusText, statusTone, formatDateTime, orDash } = require('../../utils/format');
const { paginate, stepPage } = require('../../utils/pager');

const HISTORY_STATUSES = ['ARCHIVED', 'CLOSED', 'CANCELLED'];
// 维修人员“全部”只看进入维修环节的工单，未派单到本人的待审核/待人工工单不展示。
const REPAIRER_VISIBLE = ['PENDING_ACCEPT', 'ACCEPTED', 'DELAYED', 'REPAIRED', 'CONFIRMED'];

const tabGroupsByRole = {
  STUDENT: [
    { key: 'working', label: '办理中', tabs: [
      { key: 'DRAFT', label: '草稿', statuses: ['DRAFT'] },
      { key: 'PENDING_EDIT', label: '待修改', statuses: ['PENDING_EDIT'] },
      { key: 'PENDING_REVIEW', label: '待审核', statuses: ['PENDING_REVIEW'] },
      { key: 'PENDING_ASSIGN', label: '待派单', statuses: ['PENDING_ASSIGN'] },
      { key: 'PENDING_MANUAL', label: '待人工处理', statuses: ['PENDING_MANUAL'] },
      { key: 'PENDING_ACCEPT', label: '待接单', statuses: ['PENDING_ACCEPT'] },
      { key: 'IN_REPAIR', label: '维修中', statuses: ['ACCEPTED', 'DELAYED'] },
      { key: 'PENDING_CONFIRM', label: '待学生确认', statuses: ['REPAIRED'] }
    ] },
    { key: 'history', label: '报修历史', tabs: [
      { key: 'CONFIRMED', label: '已确认', statuses: ['CONFIRMED', 'ARCHIVED'] },
      { key: 'CLOSED', label: '已关闭', statuses: ['CLOSED'] },
      { key: 'CANCELLED', label: '已撤销', statuses: ['CANCELLED'] }
    ] }
  ],
  REPAIRER: [
    { key: 'working', label: '办理中', tabs: [
      { key: 'PENDING_ACCEPT', label: '待接单', statuses: ['PENDING_ACCEPT'] },
      { key: 'IN_REPAIR', label: '维修中', statuses: ['ACCEPTED', 'DELAYED'] },
      { key: 'PENDING_CONFIRM', label: '待学生确认', statuses: ['REPAIRED'] }
    ] },
    { key: 'history', label: '报修历史', tabs: [
      { key: 'CONFIRMED', label: '已确认', statuses: ['CONFIRMED', 'ARCHIVED'] },
      { key: 'CLOSED', label: '已关闭', statuses: ['CLOSED'] },
      { key: 'CANCELLED', label: '已撤销', statuses: ['CANCELLED'] }
    ] }
  ],
  DORM_MANAGER: [
    { key: 'working', label: '办理中', tabs: [
      { key: 'PENDING_EDIT', label: '待修改', statuses: ['PENDING_EDIT'] },
      { key: 'PENDING_ASSIGN', label: '待派单', statuses: ['PENDING_ASSIGN'] },
      { key: 'PENDING_MANUAL', label: '待人工处理', statuses: ['PENDING_MANUAL'] },
      { key: 'PENDING_ACCEPT', label: '待接单', statuses: ['PENDING_ACCEPT'] },
      { key: 'IN_REPAIR', label: '维修中', statuses: ['ACCEPTED', 'DELAYED'] },
      { key: 'PENDING_CONFIRM', label: '待学生确认', statuses: ['REPAIRED'] }
    ] },
    { key: 'review', label: '审核队列', tabs: [
      { key: 'PENDING_REVIEW', label: '待审核', statuses: ['PENDING_REVIEW'] },
      { key: 'DELAY_PENDING', label: '待审核的延期申请', delayPending: true }
    ] },
    { key: 'history', label: '报修历史', tabs: [
      { key: 'CONFIRMED', label: '已确认', statuses: ['CONFIRMED', 'ARCHIVED'] },
      { key: 'CLOSED', label: '已关闭', statuses: ['CLOSED'] },
      { key: 'CANCELLED', label: '已撤销', statuses: ['CANCELLED'] }
    ] }
  ],
  ADMIN: [
    { key: 'working', label: '办理中', tabs: [
      { key: 'PENDING_EDIT', label: '待修改', statuses: ['PENDING_EDIT'] },
      { key: 'PENDING_ASSIGN', label: '待派单', statuses: ['PENDING_ASSIGN'] },
      { key: 'PENDING_MANUAL', label: '待人工处理', statuses: ['PENDING_MANUAL'] },
      { key: 'PENDING_ACCEPT', label: '待接单', statuses: ['PENDING_ACCEPT'] },
      { key: 'IN_REPAIR', label: '维修中', statuses: ['ACCEPTED', 'DELAYED'] },
      { key: 'PENDING_CONFIRM', label: '待学生确认', statuses: ['REPAIRED'] }
    ] },
    { key: 'review', label: '审核队列', tabs: [
      { key: 'PENDING_REVIEW', label: '待审核', statuses: ['PENDING_REVIEW'] },
      { key: 'DELAY_PENDING', label: '待审核的延期申请', delayPending: true }
    ] },
    { key: 'history', label: '报修历史', tabs: [
      { key: 'CONFIRMED', label: '已确认', statuses: ['CONFIRMED', 'ARCHIVED'] },
      { key: 'CLOSED', label: '已关闭', statuses: ['CLOSED'] },
      { key: 'CANCELLED', label: '已撤销', statuses: ['CANCELLED'] }
    ] }
  ]
};
const defaultTab = { STUDENT: 'PENDING_REVIEW', REPAIRER: 'PENDING_ACCEPT', DORM_MANAGER: 'PENDING_REVIEW', ADMIN: 'PENDING_MANUAL' };
const urgencyOptions = [{ value: '', label: '全部紧急程度' }, { value: 'URGENT', label: '申急' }, { value: 'NORMAL', label: '普通' }];
const kindOptions = [{ value: '', label: '全部工单性质' }, { value: 'NEW', label: '新申' }, { value: 'REWORK', label: '重申' }];
const reviewOptions = [{ value: '', label: '全部审核事项' }, { value: 'NEW', label: '新申' }, { value: 'REWORK', label: '重申' }, { value: 'DELAY', label: '延期申请' }];
const manualCategoryOptions = [{ value: '', label: '全部跟进类别' }, { value: 'DISPATCH_COORDINATION', label: '派单协调' }, { value: 'REPAIR_EXCEPTION', label: '维修超时' }, { value: 'AUDIT_OVERDUE', label: '审核逾期' }];
const manualReasonOptions = [{ value: '', label: '全部具体原因' }, { value: 'NO_MATCH', label: '暂无匹配人员' }, { value: 'OVERLOAD', label: '暂无空闲人员' }, { value: 'DISPATCH_FAILED', label: '多次派单失败' }, { value: 'REPAIR_TIMEOUT', label: '维修超时' }, { value: 'AUDIT_OVERDUE', label: '审核逾期' }];
const manualReasonCategory = { OVERLOAD: 'DISPATCH_COORDINATION', NO_MATCH: 'DISPATCH_COORDINATION', NO_CANDIDATE: 'DISPATCH_COORDINATION', DISPATCH_FAILED: 'DISPATCH_COORDINATION', MANUAL_ONLY: 'DISPATCH_COORDINATION', MANUAL_REJECTED: 'DISPATCH_COORDINATION', MANUAL_TIMEOUT: 'DISPATCH_COORDINATION', REWORK: 'DISPATCH_COORDINATION', REPAIR_TIMEOUT: 'REPAIR_EXCEPTION', AUDIT_OVERDUE: 'AUDIT_OVERDUE', DELAY_EXPIRED_UNREVIEWED: 'AUDIT_OVERDUE' };
const delayOptions = ['', 'NONE', 'PENDING', 'APPROVED', 'REJECTED'].map((value, index) => ({value, label: ['全部处理状态', '未申请延期', '待审核的延期申请', '延期申请已批准', '延期申请已驳回'][index]}));
const timeOptions = [{ value: '', label: '全部截止状态' }, { value: 'OVERDUE', label: '已逾期' }, { value: 'NEAR', label: '临近截止' }, { value: 'ON_TIME', label: '未临近' }];
const reviewSortOptions = [{ value: 'DEADLINE', label: '截止状态优先' }, { value: 'URGENT', label: '申急优先' }, { value: 'WAITING', label: '等待时间最长' }];
const deadlineSortOptions = [{ value: 'DEADLINE', label: '截止状态优先' }, { value: 'WAITING', label: '等待时间最长' }, { value: 'URGENT', label: '申急优先' }];
const assignmentSortOptions = [{ value: 'QUEUE', label: '自动派单顺序' }, { value: 'WAITING', label: '等待时间最长' }, { value: 'URGENT', label: '申急优先' }];
const manualSortOptions = [{ value: 'WAITING', label: '等待时间最长' }, { value: 'URGENT', label: '申急优先' }, { value: 'NEWEST', label: '最近进入队列' }];
const historySortOptions = [{ value: 'NEWEST', label: '完成时间最新' }, { value: 'OLDEST', label: '完成时间最早' }, { value: 'URGENT', label: '申急优先' }];

const roleTitles = {
  STUDENT: { title: '我的报修', sub: '查看处理进度、确认完成并评价' },
  REPAIRER: { title: '维修任务', sub: '只显示派给本人的工单' },
  DORM_MANAGER: { title: '楼栋报修', sub: '仅显示负责楼栋范围' },
  ADMIN: { title: '全校报修', sub: '按工单状态处理业务' }
};

const emptyTips = {
  STUDENT: '可切换状态或重置筛选查看其他工单',
  REPAIRER: '当前分类没有派给本人的工单',
  DORM_MANAGER: '当前分类没有负责楼栋的工单',
  ADMIN: '当前分类没有工单'
};

function rowMatchesTab(row, definition) {
  if (definition.key === 'PENDING_MANUAL' && (row.manual_attention || row.review_overdue)) return true;
  if (definition.delayPending) return Boolean(row.delay_pending);
  return Boolean(definition.statuses?.includes(row.current_status));
}

function queueDeadline(row, tab) {
  const deadlineType = tab === 'DELAY_PENDING' ? row.delay_pending ? '延期申请审核' : '审核' : tab === 'IN_REPAIR' ? '维修' : null;
  const item = deadlineType && (row.deadline_items || []).find(deadline => deadline.deadline_type === deadlineType);
  return item ? { ...row, time_status: item.time_status, deadline_at: item.deadline_at, queue_started_at: item.started_at, sort_wait_minutes: item.elapsed_minutes } : row;
}

function applyFilters(rows, filters) {
  const keyword = String(filters.keyword || '').trim().toLowerCase();
  const kind = filters.auditItem || filters.repairKind || '';
  return rows.filter(row => {
    if (keyword && !`${row.order_no || ''} ${row.title || ''}`.toLowerCase().includes(keyword)) return false;
    if (filters.building && String(row.building_id) !== String(filters.building)) return false;
    if (filters.workType && String(row.work_type_id) !== filters.workType) return false;
    if (filters.category && String(row.category_id) !== filters.category) return false;
    const delay = Boolean(row.delay_pending);
    if (filters.auditItem === 'NEW' && (row.rework || delay)) return false;
    if (filters.auditItem === 'REWORK' && (!row.rework || delay)) return false;
    if (filters.auditItem === 'DELAY' && !delay) return false;
    if (!filters.auditItem && kind === 'NEW' && row.rework) return false;
    if (!filters.auditItem && kind === 'REWORK' && !row.rework) return false;
    if (filters.assignmentCondition) {
      const condition = ['NO_MATCH', 'NO_CANDIDATE'].includes(row.manual_reason) ? 'NO_MATCH' : row.manual_reason || 'NORMAL';
      if (filters.assignmentCondition !== condition) return false;
    }
    if (filters.delayStatus && filters.delayStatus !== (row.delay_pending ? 'PENDING' : row.delay_status || 'NONE')) return false;
    if (filters.manualCategory && manualCategory(row) !== filters.manualCategory) return false;
    if (filters.manualReason && !manualReasonMatches(row, filters.manualReason)) return false;
    if (filters.urgency === 'URGENT' && !row.urgent) return false;
    if (filters.urgency === 'NORMAL' && row.urgent) return false;
    if (filters.timeStatus && filters.timeStatus !== row.time_status) return false;
    return true;
  });
}

function manualCategory(row) {
  const reason = row.manual_reason;
  if (row.review_overdue || reason === 'DELAY_EXPIRED_UNREVIEWED' || row.manual_category === 'AUDIT_OVERDUE') return 'AUDIT_OVERDUE';
  if (['DISPATCH_COORDINATION', 'REPAIR_EXCEPTION'].includes(row.manual_category)) return row.manual_category;
  const repairDeadline = (row.deadline_items || []).find(item => item.deadline_type === '维修');
  if (reason === 'REPAIR_TIMEOUT' || repairDeadline?.time_status === 'OVERDUE') return 'REPAIR_EXCEPTION';
  return manualReasonCategory[reason] || 'DISPATCH_COORDINATION';
}

function manualReasonMatches(row, reason) {
  if (reason === 'NO_MATCH') return ['NO_MATCH', 'NO_CANDIDATE'].includes(row.manual_reason);
  if (reason === 'AUDIT_OVERDUE') return row.review_overdue || row.manual_reason === 'DELAY_EXPIRED_UNREVIEWED';
  if (reason === 'REPAIR_TIMEOUT') return manualCategory(row) === 'REPAIR_EXCEPTION';
  return row.manual_reason === reason;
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
function sortRows(rows, sort, tab) {
  if (tab === 'PENDING_ASSIGN' && ['URGENT', 'QUEUE'].includes(sort)) return [...rows].sort(compareDispatchPriority);
  const sorted = sortByTimeAndUrgency(rows, sort, tab);
  if (tab !== 'PENDING_MANUAL' || sort !== 'URGENT') return sorted;
  // Keep audit and repair follow-ups in their existing positions.
  const assignments = sorted.filter(row => row.current_status === 'PENDING_ASSIGN').sort(compareDispatchPriority);
  let next = 0;
  return sorted.map(row => row.current_status === 'PENDING_ASSIGN' ? assignments[next++] : row);
}
function sortByTimeAndUrgency(rows, sortBy, tab) {
  if (tab === 'PENDING_REVIEW' && ['DEADLINE', 'URGENT'].includes(sortBy)) return [...rows].sort((a, b) => compareReviewPriority(a, b, sortBy));
  const rank = { OVERDUE: 0, NEAR: 1, ON_TIME: 2, NO_DEADLINE: 3 };
  const time = row => String(row.completed_at || row.queue_started_at || row.delay_started_at || row.latest_submitted_at || row.created_at || '');
  return [...rows].sort((a, b) => {
    if (sortBy === 'NEWEST') return time(b).localeCompare(time(a));
    if (sortBy === 'OLDEST') return time(a).localeCompare(time(b));
    if (sortBy === 'WAITING') return Number(b.assignment_wait_minutes ?? b.manual_wait_minutes ?? b.sort_wait_minutes ?? b.deadline_items?.[0]?.elapsed_minutes ?? 0) - Number(a.assignment_wait_minutes ?? a.manual_wait_minutes ?? a.sort_wait_minutes ?? a.deadline_items?.[0]?.elapsed_minutes ?? 0);
    if (sortBy === 'URGENT') {
      const urgency = Number(b.urgent || 0) - Number(a.urgent || 0);
      if (urgency) return urgency;
    }
    const timing = (rank[a.time_status] ?? 3) - (rank[b.time_status] ?? 3);
    return timing || String(a.deadline_at || '9999').localeCompare(String(b.deadline_at || '9999')) || String(a.created_at || '').localeCompare(String(b.created_at || ''));
  });
}

function filterFieldsFor(group, selectedTab, filters, role, buildings=[], catalog) {
  const fields = [];
  if(role==='ADMIN'||role==='REPAIRER'&&buildings.length>1)fields.push({key:'building',label:'楼栋',options:[{value:'',label:'全部楼栋'},...buildings.map(building=>({value:String(building.building_id),label:building.building_name}))]});
  if (group === 'history') {
    const categories = catalog.categories.filter(item => !filters.workType || String(item.workTypeId) === filters.workType);
    for (const [key, label, items] of [['workType', '维修工种', catalog.workTypes], ['category', '故障分类', categories]]) {
      fields.push({ key, label, options: [{ value: '', label: '全部' + label }, ...items.map(item => ({ value: String(item.id), label: item.name }))] });
    }
  }
  const needsKind = !['DRAFT', 'PENDING_ASSIGN'].includes(selectedTab);
  if (group === 'review' && selectedTab !== 'DELAY_PENDING') fields.push({ key: 'auditItem', label: '审核事项', options: reviewOptions.filter(option=>option.value!=='DELAY') });
  else if (needsKind) fields.push({ key: 'repairKind', label: '工单性质', options: kindOptions });
  if (selectedTab === 'PENDING_ASSIGN') fields.push({ key: 'assignmentCondition', label: '候派情况', options: [{value:'',label:'全部候派情况'},{value:'NORMAL',label:'正常候派'},{value:'NO_MATCH',label:'暂无匹配人员'},{value:'OVERLOAD',label:'暂无空闲人员'},{value:'DISPATCH_FAILED',label:'多次派单失败'}] });
  if (selectedTab !== 'DRAFT') fields.push({ key: 'urgency', label: '紧急程度', options: urgencyOptions });
  if (selectedTab === 'IN_REPAIR') fields.push({ key: 'delayStatus', label: '延期申请处理状态', options: delayOptions });
  if (selectedTab === 'PENDING_MANUAL') {
    fields.push({ key: 'manualCategory', label: '跟进类别', options: manualCategoryOptions });
    const reasons = manualReasonOptions.filter(option => !option.value || !filters.manualCategory || manualReasonCategory[option.value] === filters.manualCategory);
    fields.push({ key: 'manualReason', label: '具体原因', options: reasons });
  }
  const hasDeadline = !['DRAFT', 'PENDING_ASSIGN', 'PENDING_MANUAL'].includes(selectedTab) && group !== 'history';
  if (hasDeadline) fields.push({ key: 'timeStatus', label: '截止状态', options: timeOptions });
  const sortOptions=selectedTab==='PENDING_REVIEW'?reviewSortOptions:group==='history'?historySortOptions:selectedTab==='PENDING_ASSIGN'?assignmentSortOptions:hasDeadline?deadlineSortOptions:manualSortOptions;
  fields.push({ key: 'sortBy', label: '排序', options: sortOptions });
  return fields.map(field => {
    const value = filters[field.key] || (field.key === 'sortBy' ? sortOptions[0].value : '');
    const selectedIndex = Math.max(0, field.options.findIndex(option => option.value === value));
    return { ...field, selectedIndex, selectedLabel: field.options[selectedIndex].label };
  });
}

function formatDuration(value) {
  const minutes = Math.max(0, Number(value) || 0);
  if (minutes < 60) return `${minutes}分钟`;
  const hours = Math.floor(minutes / 60), rest = minutes % 60;
  return rest ? `${hours}小时${rest}分钟` : `${hours}小时`;
}

function queueProgress(row) {
  if (row.current_status === 'PENDING_ASSIGN' && ['NO_MATCH', 'NO_CANDIDATE'].includes(row.manual_reason)) {
    return ['暂无匹配人员', row.dispatch_availability || '当前楼栋没有符合工种要求的在岗维修人员。'];
  }
  if (row.review_overdue && row.delay_pending) return ['延期申请审核逾期', '请宿管尽快处理，升级后管理员也可审核。'];
  if (row.review_overdue && row.current_status === 'PENDING_REVIEW') return ['审核逾期', row.review_escalated ? '已升级，可由系统管理员代审。' : '等待宿管处理，达到升级时限后管理员可代审。'];
  if (row.delay_pending) return ['延期处理中', row.delay_supplement_pending ? '等待维修工调整预计时长。' : '等待审核，维修工可继续施工或提交维修结果。'];
  const content = {
    DRAFT: ['草稿', '报修内容尚未提交。'], PENDING_EDIT: ['待修改', '等待学生补充并重新提交。'],
    PENDING_REVIEW: ['待审核', '等待宿管审核新申或重申工单。'], PENDING_ASSIGN: [row.manual_reason === 'DISPATCH_FAILED' ? '多次派单失败' : '', row.manual_reason === 'OVERLOAD' ? '暂无空闲人员，工单保留在自动候派队列，容量释放后继续匹配。' : row.manual_reason === 'DISPATCH_FAILED' ? '本轮人员均未接手。宿管可以人工调配本楼栋维修人员，也可以请求系统管理员协调。' : '审核已通过，正在等待系统匹配可接单的维修人员。'],
    PENDING_MANUAL: [row.manual_reason_label || row.manual_reason || '待人工处理', '等待宿管协调并安排后续处理。'],
    PENDING_ACCEPT: ['待接单', `等待${row.repairer_name || '维修工'}确认接单。`], ACCEPTED: ['维修中', '维修工已接单，正在处理。'],
    DELAYED: ['维修中', row.delay_pending ? '待审核的延期申请；预计完成时间已过时转入待人工处理。' : '延期申请已通过，维修按新期限继续。'], REPAIRED: ['待学生确认', '维修工已提交结果，等待学生确认。'],
    CONFIRMED: ['已确认', '维修结果已确认。'], ARCHIVED: ['已确认', '工单已确认并归档。'], CLOSED: ['已关闭', '工单已关闭。'], CANCELLED: ['已撤销', '工单已撤销。']
  };
  return content[row.current_status] || [statusText(row.current_status), ''];
}

function deadlineLines(row) {
  if(row.confirmed_at && ['CONFIRMED','ARCHIVED'].includes(row.current_status))return [{text:'确认完成时间：'+formatDateTime(row.confirmed_at)}];
  const lines=(row.deadline_items || []).flatMap(item => {
    const type = item.deadline_type || '处理';
    const ending = item.time_status === 'OVERDUE' ? `${type}已逾期：${formatDuration(item.overdue_minutes)}` : `${type}剩余时间：${formatDuration(item.remaining_minutes)}`;
    return [
      { text: `${type}等待时长：${formatDuration(item.elapsed_minutes)}`, tone: '' },
      { text: `${type}截止时间：${formatDateTime(item.deadline_at)}`, tone: '' },
      { text: `${ending}${item.time_status === 'NEAR' ? '（临近）' : ''}`, tone: item.time_status }
    ];
  });
  if (row.current_status === 'PENDING_ASSIGN') {
    lines.push({text: dispatchPriorityText(row)}, {text: '首次入队：' + String(row.assignment_queued_at || row.queue_started_at || '—').replace('T', ' ')});
  }
  const queue = row.current_status === 'PENDING_ASSIGN' ? 'assignment' : row.current_status === 'PENDING_MANUAL' ? 'manual' : '';
  if (queue && row[queue + '_reminder_at']) {
    const label=queue==='assignment'?'候派':'协调', due=row[queue+'_wait_overdue'];
    lines.push({text:`${label}等待：${formatDuration(row[queue+'_wait_minutes'])}`},{text:`首次提醒：${formatDateTime(row[queue+'_reminder_at'])}`},{text:`${due?'已达提醒时点':'距提醒还有'} · ${formatDuration(row[queue+'_reminder_offset_minutes'])}`,tone:due?'NEAR':''});
  }
  return lines;
}

function defaultSortFor(group, tab, role) {
  if (['DORM_MANAGER', 'ADMIN'].includes(role) && (group === 'review' || tab === 'PENDING_MANUAL')) return 'URGENT';
  if (group === 'history') return 'NEWEST';
  if (tab === 'PENDING_ASSIGN') return 'QUEUE';
  if (tab === 'PENDING_MANUAL' || tab === 'DRAFT') return 'WAITING';
  return 'DEADLINE';
}

Page({
  data: {
    loading: true,
    role: 'STUDENT',
    title: '',
    sub: '',
    tab: '',
    tabs: [],
    tabGroups: [],
    activeGroup: '',
    activeStatus: '',
    filterFields: [],
    page: 1,
    pageCount: 1,
    pageSize: 10,
    pager: { page: 1, pages: 1, total: 0, size: 10 },
    emptyView: { title: '暂无工单', tip: '' },
    filters: { keyword: '', building: '', urgency: '', repairKind: '', auditItem: '', manualCategory: '', manualReason: '', delayStatus: '', timeStatus: '', sortBy: '' },
    activeList: [],
    historyList: [],
    catalog: { workTypes: [], categories: [] },
    buildings: [],
    items: [],
    pageItems: []
  },
  onShow() {
    if (getApp().requireRole(['STUDENT', 'DORM_MANAGER', 'REPAIRER', 'ADMIN'])) this.load();
    this.refreshTabBar();
  },
  /** 刷新自定义 tabBar 选中态，确保当前页高亮与角色一致 */
  refreshTabBar() {
    const tabBar = typeof this.getTabBar === 'function' ? this.getTabBar() : null;
    if (tabBar && typeof tabBar.refresh === 'function') tabBar.refresh();
  },
  async load() {
    this.setData({ loading: true });
    try {
      const user = getSession().user;
      const role = user.role;
      const groups = tabGroupsByRole[role];
      const tabs = groups.flatMap(group => group.tabs);
      const wasOverdueTab = this.data.tab === 'AUDIT_OVERDUE';
      const tab = tabs.some(item => item.key === this.data.tab) ? this.data.tab : wasOverdueTab ? 'PENDING_MANUAL' : defaultTab[role];
      const filters = { ...this.data.filters };
      if (wasOverdueTab) Object.assign(filters, { manualCategory: 'AUDIT_OVERDUE', manualReason: '', auditItem: '', repairKind: '' });
      if (tab !== this.data.tab || role !== this.data.role) filters.sortBy = '';
      const [activeRows, historyRows, catalog, buildings] = await Promise.all([
        request('/repair-orders'),
        request('/repair-history'),
        request('/repair-catalog'),
        ['ADMIN','REPAIRER'].includes(role) ? request('/buildings').catch(() => []) : Promise.resolve([])
      ]);
      const activeList = (activeRows || [])
        .filter(row => !HISTORY_STATUSES.includes(row.current_status))
        .filter(row => role !== 'REPAIRER' || String(row.repairer_user_id) === String(user.id))
        .map(row => this.decorate(row, role));
      const historyList = [...(historyRows || []), ...(activeRows || []).filter(row => row.current_status === 'CONFIRMED')].map(row => this.decorate(row, role));
      const info = roleTitles[role];
      this.setData({
        role,
        title: info.title,
        sub: info.sub,
        tab,
        filters,
        activeList,
        historyList,
        catalog: { workTypes: catalog.workTypes, categories: catalog.categories },
        buildings
      });
      this.applyTab(this.data.page);
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ loading: false });
    }
  },
  decorate(row, role) {
    const status = row.current_status;
    const tone = statusTone(status);
    const [progressTitle, progressDetail] = queueProgress(row);
    const operationLabel = role === 'DORM_MANAGER'
      ? row.delay_pending ? '审核延期申请' : status === 'PENDING_REVIEW' ? '审核' : status === 'PENDING_ACCEPT' ? '提醒接单' : '查看详情'
      : role === 'ADMIN'
      ? row.delay_pending ? row.review_escalated ? '代审延期申请' : '提醒宿管审核' : status === 'PENDING_REVIEW' ? row.review_escalated ? '代为审核' : '提醒宿管审核' : status === 'PENDING_ACCEPT' ? '提醒接单' : '查看详情'
      : role === 'REPAIRER'
       ? status === 'PENDING_ACCEPT' ? '查看接单' : ['ACCEPTED', 'DELAYED'].includes(status) ? '处理维修' : '查看工单'
      : ['DRAFT', 'PENDING_EDIT'].includes(status) ? '继续填写' : status === 'REPAIRED' ? '确认维修' : '查看进度';
    return {
      ...row,
      statusLabel: statusText(status),
      statusTone: tone,
      statusStyle: tone.replace('tag-', ''),
      scoreLabel: row.score ? `${row.score} 分` : '',
      urgentLabel: row.urgent ? '申急' : '',
      repairKindLabel: row.rework ? '重申' : '新申',
      progressTitle,
      showProgressTitle: row.review_overdue || status === 'PENDING_MANUAL' || status === 'PENDING_ASSIGN' && Boolean(progressTitle),
      progressDetail,
      deadlineLines: deadlineLines(row),
      operationLabel,
      reminderPath: operationLabel === '提醒接单' ? 'remind-accept' : operationLabel === '提醒宿管审核' ? 'remind-manager-review' : '',
      operationMode: operationLabel === '审核' || operationLabel === '代为审核' ? 'review' : operationLabel.includes('延期申请') ? 'delayReview' : '',
      delayClassLabel: row.delay_pending ? (row.review_overdue ? '延期申请审核逾期' : '待审核的延期申请') : ({APPROVED:'延期申请已批准',REJECTED:'延期申请已驳回'})[row.delay_status] || (status === 'DELAYED' ? '延期申请已批准' : ''),
      commentLabel: row.comment ? orDash(row.comment) : '',
      orderNoLabel: orDash(row.order_no),
      categoryLabel: orDash(row.category_name),
      buildingLabel: orDash(row.building_name),
      roomLabel: orDash(row.room_no),
      studentLabel: orDash(row.student_name),
      repairerLabel: orDash(row.repairer_name),
      timeLabel: formatDateTime(row.updated_at || row.created_at),
      deadlineLabel: row.repair_deadline ? `维修期限 ${formatDateTime(row.repair_deadline)}` : '',
      acceptDeadlineLabel: row.accept_deadline ? `接单截止 ${formatDateTime(row.accept_deadline)}` : '',
      dispatchHint: (role === 'ADMIN' || role === 'DORM_MANAGER') && row.dispatch_availability ? row.dispatch_availability : '',
      confirmHint: role === 'STUDENT' && status === 'REPAIRED' ? '维修已完成，请确认并填写评价' : '',
      acceptHint: role === 'REPAIRER' && status === 'PENDING_ACCEPT' ? '请在接单截止前接单或拒单（拒单需填写原因）' : '',
      delayHint: role === 'REPAIRER' && row.delay_pending ? '延期申请待宿管审核，原维修截止时间仍有效' : '',
      positionLabel: `${orDash(row.building_name)} ${orDash(row.room_no)}`
    };
  },
  buildTabGroups(groups, current, activeList, historyList) {
    return groups.map(group => ({
      key: group.key,
      label: group.label,
      tabs: group.tabs.map(item => {
        const source = group.key === 'history' ? historyList : activeList;
        let count = source.filter(row => rowMatchesTab(row, item)).length;
        if (this.data.role === 'REPAIRER' && group.key !== 'history') count = source.filter(row => REPAIRER_VISIBLE.includes(row.current_status) && rowMatchesTab(row, item)).length;
        return { key: item.key, label: item.label, count, selected: item.key === current };
      })
    }));
  },
  applyTab(page) {
    const groups = tabGroupsByRole[this.data.role] || [];
    const group = groups.find(item => item.tabs.some(tab => tab.key === this.data.tab)) || groups[0];
    const definition = group.tabs.find(item => item.key === this.data.tab) || group.tabs[0];
    let source = group.key === 'history' ? this.data.historyList : this.data.activeList;
    let items = source.filter(row => rowMatchesTab(row, definition));
    if (this.data.role === 'REPAIRER' && group.key !== 'history') items = items.filter(row => REPAIRER_VISIBLE.includes(row.current_status));
    let filterFields = filterFieldsFor(group.key, definition.key, this.data.filters,this.data.role,this.data.buildings,this.data.catalog);
    const sortOptions=filterFields.find(field=>field.key==='sortBy')?.options||[];
    const sortBy=sortOptions.some(option=>option.value===this.data.filters.sortBy)?this.data.filters.sortBy:defaultSortFor(group.key, definition.key, this.data.role);
    const filters={...this.data.filters,sortBy};
    items = sortRows(applyFilters(items.map(row => queueDeadline(row, definition.key)), filters), filters.sortBy, definition.key);
    filterFields = filterFieldsFor(group.key, definition.key, filters,this.data.role,this.data.buildings,this.data.catalog);
    const historyForCounts = group.key === 'history' ? applyFilters(this.data.historyList, filters) : this.data.historyList;
    const tabGroups = this.buildTabGroups(groups, definition.key, this.data.activeList, historyForCounts);
    const view = paginate(items, page, this.data.pageSize);
    const tip = String(this.data.filters.keyword || '').trim()
      ? '可清空工单号后重新查询'
      : emptyTips[this.data.role];
    this.setData({
      items,
      tabGroups,
      tabs: tabGroups.flatMap(item => item.tabs),
      activeGroup: group.label,
      activeStatus: definition.label,
      filters,
      filterFields,
      itemCount: items.length,
      page: view.page,
      pageCount: view.pageCount,
      pageItems: view.items,
      pager: { page: view.page, pages: view.pageCount, total: view.total, size: view.pageSize },
      emptyView: {
        title: items.length ? '' : `当前分类暂无${definition.label}工单`,
        tip: items.length ? '' : tip
      }
    });
  },
  chooseTab(event) {
    const tab = event.currentTarget.dataset.tab;
    if (tab === this.data.tab) return;
    const groups = tabGroupsByRole[this.data.role];
    const group=groups.find(item=>item.tabs.some(candidate=>candidate.key===tab));
      const filters = { ...this.data.filters, auditItem: '', repairKind: '', assignmentCondition: '', urgency: '', manualCategory: '', manualReason: '', delayStatus: '', timeStatus: '',sortBy:defaultSortFor(group?.key, tab, this.data.role) };
    if (group.key !== 'history') {
      filters.workType = '';
      filters.category = '';
    }
    this.setData({ tab, filters, page: 1 });
    this.applyTab(1);
  },
  keyword(event) {
    this.setData({ 'filters.keyword': event.detail.value,page:1 },()=>this.applyTab(1));
  },
  search() {
    this.setData({ page: 1 });
    this.applyTab(1);
  },
  reset() {
    const groups=tabGroupsByRole[this.data.role]||[],group=groups.find(item=>item.tabs.some(candidate=>candidate.key===this.data.tab));
    const filters = { keyword: '', building: '', urgency: '', repairKind: '', auditItem: '', assignmentCondition: '', manualCategory: '', manualReason: '', delayStatus: '', timeStatus: '', sortBy: defaultSortFor(group?.key, this.data.tab, this.data.role) };
    this.setData({ filters, page: 1 });
    this.applyTab(1);
  },
  changeFilter(event) {
    const key = event.currentTarget.dataset.key;
    const field = this.data.filterFields.find(item => item.key === key);
    const option = field?.options[Number(event.detail.value)];
    if (!option) return;
    const updates = { [`filters.${key}`]: option.value, page: 1 };
    if (key === 'workType' && option.value && this.data.filters.category) {
      const compatible = this.data.catalog.categories.some(item =>
        String(item.id) === this.data.filters.category && String(item.workTypeId) === option.value);
      if (!compatible) updates['filters.category'] = '';
    }
    if (key === 'manualCategory') updates['filters.manualReason'] = '';
    this.setData(updates);
    this.applyTab(1);
  },
  changePage(event) {
    const page = stepPage(this.data.page, this.data.pageCount, event.currentTarget.dataset.delta);
    if (page === this.data.page) return;
    this.applyTab(page);
  },
  create() {
    wx.navigateTo({ url: '/pages/repair-form/index' });
  },
  async remind(event) {
    const { id, path } = event.currentTarget.dataset;
    if (!['remind-accept','remind-manager-review'].includes(path)) return;
    try {
      await request(`/repair-orders/${id}/${path}`, {method:'POST'});
      wx.showToast({title:'提醒请求已处理'});
    } catch (error) {
      showError(error);
    }
  },
  detail(event) {
    const { id, mode } = event.currentTarget.dataset;
    wx.navigateTo({ url: `/pages/repair-detail/index?id=${id}${mode ? '&mode='+mode : ''}` });
  }
});
