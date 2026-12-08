const { test } = require('node:test');
const assert = require('node:assert/strict');
const { normalizeImage, extensionFromImageData, convertWebpToJpeg } = require('../utils/image');

test('normalized image extension follows the actual compressed image type', async () => {
  const originalWx = global.wx;
  let copied;
  global.wx = {
    env: { USER_DATA_PATH: '/user-data' },
    compressImage(options) { options.success({ tempFilePath: '/tmp/compressed' }); },
    getFileSystemManager() { return {
      readFile(options) { options.success({ data: 'iVBORw0KGgoAAAANSUhEUg==' }); },
      copyFile(options) { copied = options; options.success(); }
    }; }
  };
  try {
    const result = await normalizeImage('/tmp/source.heic', 'repair');
    assert.match(result, /^\/user-data\/repair-\d+-[\da-f]+\.png$/);
    assert.equal(copied.srcPath, '/tmp/compressed');
    assert.equal(copied.destPath, result);
  } finally {
    global.wx = originalWx;
  }
});

test('unsupported or unidentified compressed image types are rejected before upload', async () => {
  const originalWx = global.wx;
  global.wx = {
    env: { USER_DATA_PATH: '/user-data' },
    compressImage(options) { options.success({ tempFilePath: '/tmp/compressed' }); },
    getFileSystemManager() { return {
      readFile(options) { options.success({ data: 'UklGRgAAAAA=' }); },
      copyFile() { throw new Error('copy should not run for unsupported type'); }
    }; }
  };
  try {
    await assert.rejects(normalizeImage('/tmp/source.webp'), /无法识别图片内容/);
  } finally {
    global.wx = originalWx;
  }
});

test('binary image signatures remain supported when a platform returns ArrayBuffer', () => {
  assert.equal(extensionFromImageData(Uint8Array.from([0xff, 0xd8, 0xff, 0]).buffer), 'jpg');
  assert.equal(extensionFromImageData('data:image/png;base64,iVBORw0KGgoAAAANSUhEUg=='), 'png');
  assert.equal(extensionFromImageData('UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEALmk0mk0iIiIiIgBoSygABc6zbAAA'), 'webp');
});

test('WebP compressed output is converted to JPEG before being staged for upload', async () => {
  const originalWx = global.wx;
  let convertedSource;
  let copied;
  global.wx = {
    env: { USER_DATA_PATH: '/user-data' },
    compressImage(options) { options.success({ tempFilePath: '/tmp/compressed.webp' }); },
    getFileSystemManager() { return {
      readFile(options) { options.success({ data: 'UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEALmk0mk0iIiIiIgBoSygABc6zbAAA' }); },
      copyFile(options) { copied = options; options.success(); }
    }; }
  };
  try {
    const result = await normalizeImage('/tmp/source.png', 'repair', async source => {
      convertedSource = source;
      return '/tmp/converted.jpg';
    });
    assert.match(result, /^\/user-data\/repair-\d+-[\da-f]+\.jpg$/);
    assert.equal(convertedSource, '/tmp/compressed.webp');
    assert.equal(copied.srcPath, '/tmp/converted.jpg');
    assert.equal(copied.destPath, result);
  } finally {
    global.wx = originalWx;
  }
});

test('WebP canvas conversion exports a downscaled JPEG file', async () => {
  const originalWx = global.wx;
  const page = {};
  let drawnDimensions;
  let canvasOptions;
  const image = { width: 3000, height: 1500 };
  Object.defineProperty(image, 'src', { set() { image.onload(); } });
  const canvas = {
    createImage: () => image,
    getContext: () => ({
      clearRect() {},
      drawImage(source, x, y, width, height) { drawnDimensions = { source, x, y, width, height }; }
    })
  };
  global.wx = {
    createSelectorQuery() {
      return {
        in() { return this; },
        select() { return this; },
        fields() { return this; },
        exec(callback) { callback([{ node: canvas }]); }
      };
    },
    canvasToTempFilePath(options, currentPage) {
      canvasOptions = options;
      assert.equal(currentPage, page);
      options.success({ tempFilePath: '/tmp/converted.jpg' });
    }
  };
  try {
    const result = await convertWebpToJpeg(page, '/tmp/source.webp');
    assert.equal(result, '/tmp/converted.jpg');
    assert.deepEqual(drawnDimensions, { source: image, x: 0, y: 0, width: 2560, height: 1280 });
    assert.equal(canvas.width, 2560);
    assert.equal(canvas.height, 1280);
    assert.equal(canvasOptions.fileType, 'jpg');
    assert.equal(canvasOptions.quality, 0.86);
  } finally {
    global.wx = originalWx;
  }
});

test('multiple WebP conversions sharing one page canvas run sequentially', async () => {
  const originalWx = global.wx;
  let activeConversions = 0;
  let maxActiveConversions = 0;
  let conversionNumber = 0;
  const page = {};
  global.wx = {
    createSelectorQuery() {
      return {
        in() { return this; },
        select() { return this; },
        fields() { return this; },
        exec(callback) {
          const image = { width: 800, height: 600 };
          Object.defineProperty(image, 'src', {
            set() {
              activeConversions += 1;
              maxActiveConversions = Math.max(maxActiveConversions, activeConversions);
              image.onload();
            }
          });
          callback([{
            node: {
              createImage: () => image,
              getContext: () => ({ clearRect() {}, drawImage() {} })
            }
          }]);
        }
      };
    },
    canvasToTempFilePath(options) {
      conversionNumber += 1;
      activeConversions -= 1;
      options.success({ tempFilePath: `/tmp/converted-${conversionNumber}.jpg` });
    }
  };
  try {
    const paths = await Promise.all([
      convertWebpToJpeg(page, '/tmp/first.webp'),
      convertWebpToJpeg(page, '/tmp/second.webp')
    ]);
    assert.deepEqual(paths, ['/tmp/converted-1.jpg', '/tmp/converted-2.jpg']);
    assert.equal(maxActiveConversions, 1);
  } finally {
    global.wx = originalWx;
  }
});

test('compression failure falls back to the original JPG instead of dropping the photo', async () => {
  const originalWx = global.wx;
  let copied;
  global.wx = {
    env: { USER_DATA_PATH: '/user-data' },
    compressImage(options) { options.fail({ errMsg: 'compressImage:fail' }); },
    getFileSystemManager() { return {
      readFile(options) { options.success({ data: '/9j/4AAQSkZJRg==' }); },
      copyFile(options) { copied = options; options.success(); }
    }; }
  };
  try {
    const result = await normalizeImage('wxfile://tmp/camera-1.jpg', 'repair');
    assert.match(result, /^\/user-data\/repair-\d+-[\da-f]+\.jpg$/);
    assert.equal(copied.srcPath, 'wxfile://tmp/camera-1.jpg');
  } finally {
    global.wx = originalWx;
  }
});

test('unrecognized compressed output falls back to the original PNG', async () => {
  const originalWx = global.wx;
  let readPaths = [];
  let copied;
  global.wx = {
    env: { USER_DATA_PATH: '/user-data' },
    compressImage(options) { options.success({ tempFilePath: '/tmp/compressed' }); },
    getFileSystemManager() { return {
      readFile(options) {
        readPaths.push(options.filePath);
        options.success({ data: options.filePath === '/tmp/compressed' ? 'unknown-compressed-data' : 'iVBORw0KGgoAAAANSUhEUg==' });
      },
      copyFile(options) { copied = options; options.success(); }
    }; }
  };
  try {
    const result = await normalizeImage('wxfile://tmp/source.png', 'repair');
    assert.match(result, /^\/user-data\/repair-\d+-[\da-f]+\.png$/);
    assert.deepEqual(readPaths, ['/tmp/compressed', 'wxfile://tmp/source.png']);
    assert.equal(copied.srcPath, 'wxfile://tmp/source.png');
    assert.equal(copied.destPath, result);
  } finally {
    global.wx = originalWx;
  }
});
