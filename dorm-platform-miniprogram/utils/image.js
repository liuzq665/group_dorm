function base64Payload(data) {
  return (data.includes(',') ? data.slice(data.indexOf(',') + 1) : data).replace(/\s/g, '');
}

function bytesFromBase64(data) {
  const encoded = base64Payload(data)
    .replace(/-/g, '+')
    .replace(/_/g, '/');
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  const bytes = [];
  let accumulator = 0;
  let bitCount = 0;
  for (const character of encoded) {
    if (character === '=') break;
    const value = alphabet.indexOf(character);
    if (value < 0) return null;
    accumulator = (accumulator << 6) | value;
    bitCount += 6;
    if (bitCount >= 8) {
      bitCount -= 8;
      bytes.push((accumulator >> bitCount) & 0xff);
      accumulator &= (1 << bitCount) - 1;
      if (bytes.length === 12) break;
    }
  }
  return Uint8Array.from(bytes);
}

function imageBytes(data) {
  if (typeof data === 'string') return bytesFromBase64(data);
  if (data instanceof ArrayBuffer) return new Uint8Array(data);
  if (ArrayBuffer.isView(data)) return new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
  return null;
}

function extensionFromImageData(data) {
  const bytes = imageBytes(data);
  if (!bytes) return '';
  const isPng = bytes.length >= 8 && bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47 && bytes[4] === 0x0d && bytes[5] === 0x0a && bytes[6] === 0x1a && bytes[7] === 0x0a;
  const isJpeg = bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff;
  const isWebp = bytes.length >= 12
    && bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46
    && bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50;
  return isPng ? 'png' : isJpeg ? 'jpg' : isWebp ? 'webp' : '';
}

function targetPath(extension, prefix) {
  return `${wx.env.USER_DATA_PATH}/${prefix}-${Date.now()}-${Math.random().toString(16).slice(2)}.${extension}`;
}

let webpConversionQueue = Promise.resolve();

function unsupportedFormatError() {
  return new Error('无法识别图片内容，请选择有效的 JPG、PNG 或 WebP 图片后重试');
}

function pathExtension(filePath) {
  const fileName = String(filePath || '').split(/[?#]/)[0].split('/').pop() || '';
  return fileName.includes('.') ? fileName.split('.').pop().toLowerCase() : '';
}

function imageDataSummary(data) {
  const bytes = imageBytes(data);
  if (bytes) {
    const signature = Array.from(bytes.slice(0, 12), byte => byte.toString(16).padStart(2, '0')).join(' ');
    const dataLength = typeof data === 'string' ? base64Payload(data).length : bytes.length;
    return { dataType: typeof data === 'string' ? 'base64-string' : 'binary', dataLength, signature };
  }
  return { dataType: typeof data, dataLength: typeof data === 'string' ? base64Payload(data).length : undefined };
}

function logImageDiagnostic(stage, filePath, extra = {}) {
  if (typeof console === 'undefined' || typeof console.warn !== 'function') return;
  console.warn('[image-normalize]', { stage, fileExtension: pathExtension(filePath), ...extra });
}

function copyFileIntoUserData(srcPath, extension, prefix, resolve, reject, stage) {
  const fs = wx.getFileSystemManager();
  const path = targetPath(extension, prefix);
  fs.copyFile({
    srcPath,
    destPath: path,
    success: () => resolve(path),
    fail: error => {
      logImageDiagnostic(`${stage}-copy-failed`, srcPath, { errMsg: error?.errMsg || '' });
      reject(error);
    }
  });
}

function copyDetectedImage(srcPath, extension, prefix, convertWebp, resolve, reject, stage) {
  if (extension !== 'webp') {
    copyFileIntoUserData(srcPath, extension, prefix, resolve, reject, stage);
    return;
  }
  if (typeof convertWebp !== 'function') {
    reject(new Error('图片为 WebP 格式，当前页面缺少 JPEG 转换画布'));
    return;
  }
  logImageDiagnostic(`${stage}-webp-conversion-started`, srcPath);
  Promise.resolve()
    .then(() => convertWebp(srcPath))
    .then(jpegPath => copyFileIntoUserData(jpegPath, 'jpg', prefix, resolve, reject, `${stage}-converted`))
    .catch(error => {
      logImageDiagnostic(`${stage}-webp-conversion-failed`, srcPath, { errMsg: error?.errMsg || error?.message || '' });
      reject(error);
    });
}

/** 把图片转存到用户目录，遇到 WebP 时先转成后端支持的 JPEG */
function copyIntoUserData(srcPath, prefix, convertWebp, resolve, reject, stage = 'original') {
  const fs = wx.getFileSystemManager();
  fs.readFile({
    filePath: srcPath,
    encoding: 'base64',
    success: result => {
      const extension = extensionFromImageData(result.data);
      if (!extension) {
        logImageDiagnostic(`${stage}-format-unrecognized`, srcPath, imageDataSummary(result.data));
        reject(unsupportedFormatError());
        return;
      }
      copyDetectedImage(srcPath, extension, prefix, convertWebp, resolve, reject, stage);
    },
    fail: error => {
      logImageDiagnostic(`${stage}-read-failed`, srcPath, { errMsg: error?.errMsg || '' });
      reject(error);
    }
  });
}

/** 微信小程序原生 canvas 将 WebP 绘制并导出为 JPEG，供后端图片接口接收 */
function convertWebpToJpegOnce(page, filePath) {
  return new Promise((resolve, reject) => {
    wx.createSelectorQuery().in(page)
      .select('#image-format-canvas')
      .fields({ node: true })
      .exec(result => {
        const canvas = result?.[0]?.node;
        if (!canvas || typeof canvas.createImage !== 'function') {
          reject(new Error('找不到图片转换画布，请重新编译后重试'));
          return;
        }
        const image = canvas.createImage();
        image.onerror = () => reject(new Error('小程序无法读取这张 WebP 图片'));
        image.onload = () => {
          const sourceWidth = Number(image.width || image.naturalWidth);
          const sourceHeight = Number(image.height || image.naturalHeight);
          if (!sourceWidth || !sourceHeight) {
            reject(new Error('无法获取图片尺寸'));
            return;
          }
          const scale = Math.min(1, 2560 / Math.max(sourceWidth, sourceHeight));
          const width = Math.max(1, Math.round(sourceWidth * scale));
          const height = Math.max(1, Math.round(sourceHeight * scale));
          canvas.width = width;
          canvas.height = height;
          const context = canvas.getContext('2d');
          if (!context || typeof wx.canvasToTempFilePath !== 'function') {
            reject(new Error('当前微信运行环境不支持图片转换'));
            return;
          }
          context.clearRect(0, 0, width, height);
          context.drawImage(image, 0, 0, width, height);
          wx.canvasToTempFilePath({
            canvas,
            x: 0,
            y: 0,
            width,
            height,
            destWidth: width,
            destHeight: height,
            fileType: 'jpg',
            quality: 0.86,
            success: result => result.tempFilePath
              ? resolve(result.tempFilePath)
              : reject(new Error('JPEG 转换未生成图片文件')),
            fail: error => reject(new Error(`WebP 转 JPEG 失败：${error?.errMsg || '未知错误'}`))
          }, page);
        };
        image.src = filePath;
      });
  });
}

/** 多图选择会并行进入处理流程，共用画布时将 WebP 转换排队执行 */
function convertWebpToJpeg(page, filePath) {
  const conversion = webpConversionQueue.catch(() => {}).then(() => convertWebpToJpegOnce(page, filePath));
  webpConversionQueue = conversion.catch(() => {});
  return conversion;
}

/**
 * 压缩并转存到用户目录，返回可上传的本地路径。
 * 压缩失败时不再直接放弃：原图本身就是 JPG/PNG 就按原图转存，避免“选了图却没有附件”。
 */
function normalizeImage(filePath, prefix = 'image', convertWebp) {
  return new Promise((resolve, reject) => {
    if (typeof console !== 'undefined' && typeof console.info === 'function') {
      console.info('[image-normalize] normalizeImage invoked', { flow: prefix, sourceExtension: pathExtension(filePath) });
    }
    const fallback = reason => {
      logImageDiagnostic('fallback-to-original', filePath, { reason });
      copyIntoUserData(filePath, prefix, convertWebp, resolve, reject, 'original');
    };
    wx.compressImage({
      src: filePath,
      quality: 85,
      success: compressed => {
        const fs = wx.getFileSystemManager();
        fs.readFile({
          filePath: compressed.tempFilePath,
          encoding: 'base64',
          success: result => {
            const extension = extensionFromImageData(result.data);
            if (!extension) {
              logImageDiagnostic('compressed-format-unrecognized', compressed.tempFilePath, imageDataSummary(result.data));
              fallback('compressed-format-unrecognized');
              return;
            }
            copyDetectedImage(
              compressed.tempFilePath,
              extension,
              prefix,
              convertWebp,
              resolve,
              error => {
                logImageDiagnostic('compressed-copy-or-conversion-failed', compressed.tempFilePath, { errMsg: error?.errMsg || error?.message || '' });
                fallback('compressed-copy-or-conversion-failed');
              },
              'compressed'
            );
          },
          fail: error => {
            logImageDiagnostic('compressed-read-failed', compressed.tempFilePath, { errMsg: error?.errMsg || '' });
            fallback('compressed-read-failed');
          }
        });
      },
      fail: error => {
        logImageDiagnostic('compression-failed', filePath, { errMsg: error?.errMsg || '' });
        fallback('compression-failed');
      }
    });
  });
}

module.exports = { normalizeImage, extensionFromImageData, convertWebpToJpeg };
