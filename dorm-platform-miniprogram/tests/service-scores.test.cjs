const { test, after } = require('node:test');
const assert = require('node:assert/strict');

const requestModule = require('../utils/request');
const original = {
  request: requestModule.request,
  getSession: requestModule.getSession,
  showError: requestModule.showError,
  Page: global.Page,
  wx: global.wx
};

function loadPage() {
  const writes = [], toasts = [];
  requestModule.request = async (path, options = {}) => {
    if (options.method === 'POST') writes.push(options.data);
    return {
      people: [{ user_id: 3, name: '维修工', scope: '' }], entries: [],
      manualEvents: [{ eventCode: 'REPAIRER_UNJUSTIFIED_REFUSAL', eventType: '拒单经核实无正当理由', points: -1, rule: '核对拒单原因后登记。' }]
    };
  };
  requestModule.getSession = () => ({ user: { role: 'ADMIN' } });
  requestModule.showError = error => { throw error; };
  global.wx = { showToast: value => toasts.push(value) };
  delete require.cache[require.resolve('../pages/service-scores/index')];
  let definition;
  global.Page = value => { definition = value; };
  require('../pages/service-scores/index');
  const page = {
    data: JSON.parse(JSON.stringify(definition.data)),
    setData(values) { Object.assign(this.data, values); }
  };
  for (const [key, value] of Object.entries(definition)) if (typeof value === 'function') page[key] = value;
  Object.assign(page.data, {
    targets: [{ user_id: 3 }], manualEvents: [{ eventCode: 'REPAIRER_UNJUSTIFIED_REFUSAL', eventType: '拒单经核实无正当理由', points: -1 }],
    eventCode: 'REPAIRER_UNJUSTIFIED_REFUSAL', referenceLabel: 'WX202611250001', reason: '核对派单记录和维修工说明，无合理原因。'
  });
  return { page, writes, toasts };
}

test('管理员登记只能提交后端定义的事项，不允许自填分值或事项', async () => {
  const { page, writes } = loadPage();
  await page.submitEntry();
  assert.deepEqual(writes, [{
    roleCode: 'REPAIRER', userId: 3, eventCode: 'REPAIRER_UNJUSTIFIED_REFUSAL',
    referenceLabel: 'WX202611250001', reason: '核对派单记录和维修工说明，无合理原因。'
  }]);
  assert.equal(Object.hasOwn(writes[0], 'points'), false);
  assert.equal(Object.hasOwn(writes[0], 'eventType'), false);
});

test('没有选择有效事项、关联工单或核查依据时不提交', async () => {
  const { page, writes, toasts } = loadPage();
  page.data.eventCode = 'FREE_TEXT';
  page.data.reason = '';
  await page.submitEntry();
  assert.equal(writes.length, 0);
  assert.equal(toasts.length, 1);
});

after(() => {
  requestModule.request = original.request;
  requestModule.getSession = original.getSession;
  requestModule.showError = original.showError;
  global.Page = original.Page;
  global.wx = original.wx;
});
