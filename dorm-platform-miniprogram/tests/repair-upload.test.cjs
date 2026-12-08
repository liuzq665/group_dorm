const { test } = require('node:test');
const assert = require('node:assert/strict');

test('saving a repair uploads every photo to /files and submits their IDs', async () => {
  let page;
  const uploads = [], requests = [];
  const original = { wx: global.wx, Page: global.Page, setTimeout: global.setTimeout };
  global.Page = value => { page = value; };
  global.setTimeout = () => 0;
  global.wx = {
    env: { USER_DATA_PATH: '/user-data' },
    getStorageSync: () => ({ token: 'test-session' }),
    showLoading() {}, hideLoading() {},
    showToast(value) { assert.notEqual(value.icon, 'none', value.title); },
    compressImage(options) { options.success({ tempFilePath: `${options.src}.compressed` }); },
    getFileSystemManager() { return {
      readFile(options) { assert.equal(options.encoding, 'base64'); options.success({ data: '/9j/4AAQSkZJRg==' }); },
      copyFile(options) { assert.ok(options.destPath.endsWith('.jpg')); options.success(); }
    }; },
    uploadFile(options) {
      uploads.push(options);
      options.success({ statusCode: 200, data: JSON.stringify({ code: 0, data: { fileId: uploads.length } }) });
    },
    request(options) {
      requests.push(options);
      options.success({ statusCode: 200, data: { code: 0, data: { orderId: 10 } } });
    }
  };
  try {
    require('../pages/repair-form/index');
    page.data = {
      ...page.data,
      files: [{ path: 'first.jpg', name: '现场照片1' }, { path: 'second.jpg', name: '现场照片2' }],
      workTypes: [{ id: 1, name: '水暖维修' }],
      workTypeIndex: 0,
      workTypeName: '水暖维修',
      workTypeChosen: true,
      categories: [{ id: 1, name: '水暖维修', workTypeId: 1 }],
      filteredCategories: [{ id: 1, name: '水暖维修', workTypeId: 1 }],
      categoryIndex: 0,
      categoryName: '水暖维修',
      categoryChosen: true,
      form: { title: '漏水', description: '水龙头漏水' }
    };
    page.setData = function setData(values) { Object.assign(this.data, values); };
    assert.match(await page.normalizeImage('camera.heic'), /^\/user-data\/repair-\d+-[\da-f]+\.jpg$/);
    await page.save({ currentTarget: { dataset: { submit: 'true' } } });
    assert.equal(uploads.length, 2);
    for (const upload of uploads) {
      assert.ok(['first.jpg', 'second.jpg'].includes(upload.filePath), upload.filePath);
      assert.ok(upload.url.endsWith('/api/v1/files'), upload.url);
      assert.equal(upload.header.Authorization, 'Bearer test-session');
    }
    assert.deepEqual(requests[0].data.fileIds, [1, 2]);
    assert.ok(requests[1].url.endsWith('/repair-orders/10/submit'));
  } finally {
    Object.assign(global, original);
  }
});
