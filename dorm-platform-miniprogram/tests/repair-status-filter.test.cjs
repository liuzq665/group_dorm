const { test, after } = require('node:test');
const assert = require('node:assert/strict');

const requestModule = require('../utils/request');
const original = { request: requestModule.request, getSession: requestModule.getSession, showError: requestModule.showError, Page: global.Page };

const active = [
  { order_id: 1, title: '水龙头漏水', current_status: 'PENDING_REVIEW', order_no: 'WX1', review_overdue: true, manual_attention: true, manual_category: 'REPAIR_EXCEPTION', urgent: 0, time_status: 'OVERDUE', updated_at: '2026-11-10T10:00:00' },
  { order_id: 2, title: '灯管损坏', current_status: 'PENDING_MANUAL', order_no: 'WX2', building_id: 1, updated_at: '2026-11-10T11:00:00' },
  { order_id: 3, title: '门锁损坏', current_status: 'PENDING_ACCEPT', order_no: 'WX3', updated_at: '2026-11-10T12:00:00' },
  { order_id: 4, title: '水管漏水', current_status: 'ACCEPTED', order_no: 'WX4', updated_at: '2026-11-10T13:00:00' },
  { order_id: 5, title: '马桶堵塞', current_status: 'DELAYED', order_no: 'WX5', delay_pending: false, updated_at: '2026-11-10T14:00:00' },
  { order_id: 6, title: '空调不制冷', current_status: 'REPAIRED', order_no: 'WX6', updated_at: '2026-11-10T15:00:00' },
  { order_id: 7, title: '草稿报修', current_status: 'DRAFT', order_no: 'WX7', updated_at: '2026-11-10T09:00:00' },
  { order_id: 9, title: '延期申请审核逾期', current_status: 'DELAYED', delay_pending: true, review_overdue: true, manual_attention: true, manual_category: 'REPAIR_EXCEPTION', delay_overdue: true, order_no: 'WX9', updated_at: '2026-11-10T16:00:00' },
  { order_id: 10, title: '多次派单失败', current_status: 'PENDING_ASSIGN', manual_reason: 'DISPATCH_FAILED', dispatch_failure_count: 3, order_no: 'WX10', updated_at: '2026-11-10T17:00:00' },
  { order_id: 11, title: '普通候派', current_status: 'PENDING_ASSIGN', urgent: 0, rework: 0, dispatch_failure_count: 0, assignment_queued_at: '2026-11-10T10:00:00', order_no: 'WX11' },
  { order_id: 12, title: '重申候派', current_status: 'PENDING_ASSIGN', urgent: 0, rework: 1, dispatch_failure_count: 0, assignment_queued_at: '2026-11-10T12:00:00', order_no: 'WX12' },
  { order_id: 13, title: '申急候派', current_status: 'PENDING_ASSIGN', urgent: 1, rework: 0, dispatch_failure_count: 0, assignment_queued_at: '2026-11-10T11:00:00', order_no: 'WX13' }
];
const history = [
  { order_id: 8, title: '已归档工单', current_status: 'ARCHIVED', work_type_id: 1, category_id: 11, order_no: 'WX8', updated_at: '2026-10-01T10:00:00' }
];

function loadPage(role) {
  delete require.cache[require.resolve('../pages/repairs/index')];
  requestModule.request = async path => {
    if (path === '/repair-catalog') return {
      workTypes: [{ id: 1, name: '水暖维修' }, { id: 2, name: '电气维修' }],
      categories: [{ id: 11, name: '水龙头漏水', workTypeId: 1 }, { id: 22, name: '灯具故障', workTypeId: 2 }]
    };
    if (path.startsWith('/repair-history')) return history;
    if (path.startsWith('/repair-orders')) return active;
    if (path.startsWith('/buildings')) return [{ building_id: 1, building_name: '至善一号楼' }, { building_id: 2, building_name: '明德二号楼' }];
    throw new Error(`未知请求 ${path}`);
  };
  requestModule.getSession = () => ({ user: { role } });
  requestModule.showError = error => { throw error; };
  let definition;
  global.Page = value => { definition = value; };
  require('../pages/repairs/index');
  const page = {
    data: JSON.parse(JSON.stringify(definition.data)),
    setData(values) {
      for (const [path, value] of Object.entries(values)) {
        const parts = path.split('.');
        let target = this.data;
        for (const part of parts.slice(0, -1)) target = target[part];
        target[parts.at(-1)] = value;
      }
    }
  };
  for (const [key, value] of Object.entries(definition)) if (typeof value === 'function') page[key] = value;
  return { definition, page };
}

test('工单导航按办理中、审核队列、报修历史分组，人工跟进也包含其他状态下的逾期事项', async () => {
  const { definition, page } = loadPage('DORM_MANAGER');
  await definition.load.call(page);
  assert.deepEqual(page.data.tabGroups.map(group => group.label), ['办理中', '审核队列', '报修历史']);
  assert.deepEqual(page.data.items.map(row => row.current_status), ['PENDING_REVIEW']);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'PENDING_MANUAL' } } });
  assert.deepEqual(page.data.items.map(row => row.order_id), [1, 2, 9]);
});

test('学生看到业务办理状态和历史状态，不显示管理审核队列', async () => {
  const { definition, page } = loadPage('STUDENT');
  await definition.load.call(page);
  assert.deepEqual(page.data.tabGroups.map(group => group.label), ['办理中', '报修历史']);
  const labels = page.data.tabs.map(tab => tab.label);
  assert.deepEqual(labels, ['草稿', '待修改', '待审核', '待派单', '待人工处理', '待接单', '维修中', '待学生确认', '已确认', '已关闭', '已撤销']);
  assert.deepEqual(page.data.items.map(row => row.current_status), ['PENDING_REVIEW']);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'IN_REPAIR' } } });
  assert.deepEqual(page.data.items.map(row => row.current_status).sort(), ['ACCEPTED', 'DELAYED', 'DELAYED']);
});

test('历史分组只包含已确认、已关闭和已撤销记录', async () => {
  const { definition, page } = loadPage('STUDENT');
  await definition.load.call(page);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'CONFIRMED' } } });
  assert.deepEqual(page.data.items.map(row => row.current_status), ['ARCHIVED']);
});

test('维修端状态仅包含本人办理中任务和历史，不出现审核队列', async () => {
  const { definition, page } = loadPage('REPAIRER');
  await definition.load.call(page);
  assert.deepEqual(page.data.tabGroups.map(group => group.label), ['办理中', '报修历史']);
  assert.deepEqual(page.data.tabs.map(tab => tab.label), ['待接单', '维修中', '待学生确认', '已确认', '已关闭', '已撤销']);
});

test('审核逾期保留在原审核事项，并归入待人工跟进的审核逾期类别', async () => {
  for (const role of ['DORM_MANAGER', 'ADMIN']) {
    const { definition, page } = loadPage(role);
    await definition.load.call(page);
    const delayTab = page.data.tabs.find(item => item.key === 'DELAY_PENDING');
    assert.equal(delayTab.label, '待审核的延期申请');
    assert.equal(delayTab.count, 1);
    assert.equal(page.data.tabs.some(item => item.key === 'AUDIT_OVERDUE'), false);
    assert.equal(page.data.tabs.find(item => item.key === 'PENDING_REVIEW').count, 1);
    definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'PENDING_MANUAL' } } });
    assert.deepEqual(page.data.items.map(item => item.order_id).sort(), [1, 2, 9]);
    const category = page.data.filterFields.find(item => item.key === 'manualCategory');
    assert.deepEqual(category.options.map(option => option.value), ['', 'DISPATCH_COORDINATION', 'REPAIR_EXCEPTION', 'AUDIT_OVERDUE']);
    definition.changeFilter.call(page, { currentTarget: { dataset: { key: 'manualCategory' } }, detail: { value: 1 } });
    assert.deepEqual(page.data.filterFields.find(field => field.key === 'manualReason').options.map(option => option.label),
      ['全部具体原因', '暂无匹配人员', '暂无空闲人员', '多次派单失败']);
    definition.changeFilter.call(page, { currentTarget: { dataset: { key: 'manualCategory' } }, detail: { value: 3 } });
    assert.deepEqual(page.data.items.map(item => item.order_id).sort(), [1, 9]);
    assert.equal(page.data.filterFields.find(item => item.key === 'manualReason').options.at(-1).value, 'AUDIT_OVERDUE');
    definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'DELAY_PENDING' } } });
    assert.deepEqual(page.data.items.map(item => item.order_id), [9]);
    assert.equal(page.data.items.find(item => item.order_id === 9).progressTitle, '延期申请审核逾期');
  }
});

test('审核、办理和历史状态显示各自需要的筛选项', async () => {
  const { definition, page } = loadPage('DORM_MANAGER');
  await definition.load.call(page);
  assert.deepEqual(page.data.filterFields.map(field => field.key), ['auditItem', 'urgency', 'timeStatus', 'sortBy']);
  assert.deepEqual(page.data.filterFields.find(field => field.key === 'auditItem').options.map(option => option.value), ['', 'NEW', 'REWORK']);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'DELAY_PENDING' } } });
  assert.deepEqual(page.data.filterFields.map(field => field.key), ['repairKind', 'urgency', 'timeStatus', 'sortBy']);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'IN_REPAIR' } } });
  assert.deepEqual(page.data.filterFields.map(field => field.key), ['repairKind', 'urgency', 'delayStatus', 'timeStatus', 'sortBy']);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'CONFIRMED' } } });
  assert.deepEqual(page.data.filterFields.map(field => field.key), ['workType', 'category', 'repairKind', 'urgency', 'sortBy']);
});

test('四端历史工种联动分类、列表和页签数量', async () => {
  for (const role of ['STUDENT', 'DORM_MANAGER', 'REPAIRER', 'ADMIN']) {
    const { page } = loadPage(role);
    await page.load();
    const tab = key => page.chooseTab({ currentTarget: { dataset: { tab: key } } });
    const choose = (key, index) => page.changeFilter({ currentTarget: { dataset: { key } }, detail: { value: index } });
    const categories = () => page.data.filterFields.find(field => field.key === 'category').options.map(option => option.label);
    tab('CONFIRMED');
    choose('category', 1);
    choose('workType', 1);
    assert.equal(page.data.filters.category, '11');
    assert.deepEqual(categories(), ['全部故障分类', '水龙头漏水']);
    assert.equal(page.data.itemCount, 1);
    choose('workType', 2);
    assert.equal(page.data.filters.category, '');
    assert.deepEqual(categories(), ['全部故障分类', '灯具故障']);
    assert.equal(page.data.itemCount, 0);
    for (const key of ['CLOSED', 'CANCELLED']) {
      tab(key);
      assert.equal(page.data.filters.workType, '2');
      assert.equal(page.data.tabs.find(item => item.key === 'CONFIRMED').count, 0);
    }
    page.reset();
    assert.equal(categories().length, 3);
    assert.equal(page.data.tabs.find(item => item.key === 'CONFIRMED').count, 1);
  }
});

test('待审核队列先按截止状态、申急、重申、截止和本轮提交时间排序，再分页', async () => {
  const { page } = loadPage('DORM_MANAGER');
  await page.load();
  const cases = [
    ['ON_TIME', 1, true, '11:00', '09:00'],
    ['NEAR', 1, false, '10:00', '08:00'],
    ['OVERDUE', 0, false, '09:00', '07:45'],
    ['OVERDUE', 0, true, '09:30', '07:30'],
    ['OVERDUE', 1, false, '09:45', '07:45'],
    ['OVERDUE', 1, true, '09:50', '07:50'],
    ['OVERDUE', 0, false, '09:00', '07:15']
  ];
  page.data.activeList = cases.map(([time_status, urgent, rework, deadline_at, submitted], index) => ({
    order_id: index + 1, current_status: 'PENDING_REVIEW', time_status, urgent, rework, deadline_at,
    latest_submitted_at: submitted, sort_wait_minutes: 100 - index
  }));
  page.data.pageSize = 3;
  page.applyTab(1);
  assert.equal(page.data.filters.sortBy, 'URGENT');
  assert.deepEqual(page.data.items.map(row => row.order_id), [6, 5, 2, 1, 4, 7, 3]);
  page.changeFilter({ currentTarget: { dataset: { key: 'sortBy' } }, detail: { value: 0 } });
  assert.deepEqual(page.data.items.map(row => row.order_id), [6, 5, 4, 7, 3, 2, 1]);
  page.applyTab(2);
  assert.deepEqual(page.data.pageItems.map(row => row.order_id), [7, 3, 2]);
  const sort = page.data.filterFields.find(field => field.key === 'sortBy');
  assert.deepEqual(sort.options.map(option => option.value), ['DEADLINE', 'URGENT', 'WAITING']);
  const selectSort = index => page.changeFilter({ currentTarget: { dataset: { key: 'sortBy' } }, detail: { value: index } });
  selectSort(1);
  assert.deepEqual(page.data.items.map(row => row.order_id), [6, 5, 2, 1, 4, 7, 3]);
  assert.deepEqual(page.data.pageItems.map(row => row.order_id), [6, 5, 2]);
  selectSort(2);
  assert.deepEqual(page.data.items.map(row => row.order_id), [1, 2, 3, 4, 5, 6, 7]);
});

test('筛选和简单排序作用于当前状态队列，分页使用筛选后的结果', async () => {
  const { definition, page } = loadPage('STUDENT');
  page.data.pageSize = 1;
  await definition.load.call(page);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'IN_REPAIR' } } });
  assert.equal(page.data.pageCount, 3);
  definition.changePage.call(page, { currentTarget: { dataset: { delta: '1' } } });
  assert.equal(page.data.page, 2);
  assert.equal(page.data.pageItems.length, 1);
  page.data.filters.keyword = 'WX4';
  definition.search.call(page);
  assert.deepEqual(page.data.items.map(row => row.order_no), ['WX4']);
  assert.equal(page.data.tabs.find(item => item.key === 'IN_REPAIR').count, 3);
});

for (const role of ['DORM_MANAGER', 'ADMIN']) test(role + ' 审核与人工跟进默认申急优先，待派单按派单顺序', async () => {
  const { definition, page } = loadPage(role);
  await definition.load.call(page);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'PENDING_ASSIGN' } } });
  const sort = page.data.filterFields.find(field => field.key === 'sortBy');
  assert.deepEqual(sort.options.map(option => option.value), ['QUEUE', 'WAITING', 'URGENT']);
  for (const tab of ['PENDING_ASSIGN', 'PENDING_MANUAL', 'DELAY_PENDING', 'PENDING_REVIEW']) {
    page.chooseTab({ currentTarget: { dataset: { tab } } });
    const expected = tab === 'PENDING_ASSIGN' ? 'QUEUE' : 'URGENT';
    assert.equal(page.data.filters.sortBy, expected);
    page.reset();
    assert.equal(page.data.filters.sortBy, expected);
  }
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'IN_REPAIR' } } });
  const deadlineSort = page.data.filterFields.find(field => field.key === 'sortBy');
  assert.deepEqual(deadlineSort.options.map(option => option.value), ['DEADLINE', 'WAITING', 'URGENT']);
});

test('管理员待派单默认展示自动派单顺序', async () => {
  const { definition, page } = loadPage('ADMIN');
  await definition.load.call(page);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'PENDING_ASSIGN' } } });
  assert.deepEqual(page.data.items.map(row => row.order_id), [13, 10, 12, 11]);
});

test('待派单按候派情况筛选且多次未接手仍在待派单队列', async () => {
  const { definition, page } = loadPage('DORM_MANAGER');
  await definition.load.call(page);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'PENDING_ASSIGN' } } });
  assert.equal(page.data.filterFields.some(field => field.key === 'repairKind'), false);
  const condition = page.data.filterFields.find(field => field.key === 'assignmentCondition');
  assert.deepEqual(condition.options.map(option => option.value), ['', 'NORMAL', 'NO_MATCH', 'OVERLOAD', 'DISPATCH_FAILED']);
  assert.equal(page.data.items[0].order_id, 13);
  definition.changeFilter.call(page, { currentTarget: { dataset: { key: 'assignmentCondition' } }, detail: { value: condition.options.findIndex(option => option.value === 'DISPATCH_FAILED') } });
  assert.deepEqual(page.data.items.map(row => row.order_id), [10]);
  assert.equal(page.data.items[0].progressTitle, '多次派单失败');
  assert.equal(page.data.tabs.find(tab => tab.key === 'PENDING_ASSIGN').count, 4);
});

test('系统管理员可以在状态队列中按楼栋筛选', async () => {
  const { definition, page } = loadPage('ADMIN');
  await definition.load.call(page);
  const building = page.data.filterFields.find(field => field.key === 'building');
  assert.deepEqual(building.options.map(option => option.label), ['全部楼栋', '至善一号楼', '明德二号楼']);
  definition.changeFilter.call(page, { currentTarget: { dataset: { key: 'building' } }, detail: { value: 1 } });
  assert.deepEqual(page.data.items.map(row => row.order_id), [2]);
});

test('状态文案使用统一口径', async () => {
  const { definition, page } = loadPage('STUDENT');
  await definition.load.call(page);
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'PENDING_MANUAL' } } });
  assert.equal(page.data.items.find(item => item.current_status === 'PENDING_MANUAL').statusLabel, '需人工跟进');
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'IN_REPAIR' } } });
  const byStatus = Object.fromEntries(page.data.items.map(item => [item.current_status, item.statusLabel]));
  assert.equal(byStatus.ACCEPTED, '维修中');
  definition.chooseTab.call(page, { currentTarget: { dataset: { tab: 'PENDING_CONFIRM' } } });
  assert.equal(page.data.items[0].statusLabel, '待确认');
});

test.after(() => {
  requestModule.request = original.request;
  requestModule.getSession = original.getSession;
  requestModule.showError = original.showError;
  global.Page = original.Page;
});
