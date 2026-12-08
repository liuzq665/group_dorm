const { test } = require('node:test');
const assert = require('node:assert/strict');
const requestModule = require('../utils/request');

test('维修类型筛选故障分类，编辑时恢复原类型并提交对应分类', async () => {
  const original = {
    request: requestModule.request,
    upload: requestModule.upload,
    showError: requestModule.showError,
    Page: global.Page,
    wx: global.wx,
    setTimeout: global.setTimeout
  };
  const requests = [];
  const catalog = {
    workTypes: [{ id: 1, name: '水暖维修' }, { id: 2, name: '电路维修' }],
    categories: [
      { id: 11, name: '水龙头漏水', workTypeId: 1 },
      { id: 12, name: '下水道堵塞', workTypeId: 1 },
      { id: 21, name: '灯具故障', workTypeId: 2 }
    ]
  };
  requestModule.request = async (path, options = {}) => {
    requests.push({ path, options });
    if (path === '/repair-catalog') return catalog;
    if (path === '/repair-orders/42') return { category_id: 21, files: [] };
    if (path === '/repair-orders') return { orderId: 43 };
    throw new Error(`Unexpected request ${path}`);
  };
  requestModule.upload = async () => 99;
  requestModule.showError = error => { throw error; };
  global.Page = definition => { global.repairFormDefinition = definition; };
  global.setTimeout = () => 0;
  global.wx = {
    showLoading() {},
    hideLoading() {},
    showToast() {},
    redirectTo() {}
  };

  try {
    delete require.cache[require.resolve('../pages/repair-form/index')];
    require('../pages/repair-form/index');
    const definition = global.repairFormDefinition;
    const page = {
      data: { ...definition.data },
      setData(values) { Object.assign(this.data, values); }
    };

    await definition.load.call(page);
    definition.workType.call(page, { detail: { value: '0' } });
    assert.deepEqual(page.data.filteredCategories.map(item => item.id), [11, 12]);
    definition.category.call(page, { detail: { value: '1' } });
    assert.equal(page.data.categoryName, '下水道堵塞');

    definition.workType.call(page, { detail: { value: '1' } });
    assert.deepEqual(page.data.filteredCategories.map(item => item.id), [21]);
    assert.equal(page.data.categoryChosen, false);
    definition.category.call(page, { detail: { value: '0' } });
    assert.equal(page.data.categoryName, '灯具故障');

    page.data.form = { title: '灯具不亮', description: '房间顶灯不亮', urgent: false };
    page.data.files = [{ path: '/tmp/photo.png' }];
    await definition.save.call(page, { currentTarget: { dataset: { submit: 'false' } } });
    assert.deepEqual(requests.map(item => item.path), ['/repair-catalog', '/repair-orders']);
    assert.equal(requests[1].options.data.categoryId, 21);

    page.data.editing = true;
    page.data.orderId = '42';
    await definition.load.call(page);
    assert.equal(page.data.workTypeName, '电路维修');
    assert.deepEqual(page.data.filteredCategories.map(item => item.id), [21]);
    assert.equal(page.data.categoryName, '灯具故障');
    assert.equal(page.data.categoryChosen, true);
  } finally {
    requestModule.request = original.request;
    requestModule.upload = original.upload;
    requestModule.showError = original.showError;
    global.Page = original.Page;
    global.wx = original.wx;
    global.setTimeout = original.setTimeout;
    delete global.repairFormDefinition;
    delete require.cache[require.resolve('../pages/repair-form/index')];
  }
});
