//! 基于 libwebp-sys 0.14（内嵌 libwebp 1.6.0）的 WebP 编码薄封装。
//!
//! 原先用 `webp` crate 0.3，但它把 `libwebp-sys` 锁在 ^0.9.3（libwebp 1.3.1），
//! semver 不允许升到 0.14。这里直接走 FFI，逻辑与 `webp::Encoder::encode_advanced`
//! 等价：`WebPConfig` 由调用方填好后传入，本函数负责装配 `WebPPicture`、导入像素、
//! 调 `WebPEncode`，再把结果拷回 `Vec<u8>`。

use libwebp_sys::{
    WebPConfig, WebPEncode, WebPMemoryWrite, WebPMemoryWriter, WebPMemoryWriterClear,
    WebPMemoryWriterInit, WebPPicture, WebPPictureFree, WebPPictureImportRGB,
    WebPPictureImportRGBA, WebPValidateConfig,
};
use std::ffi::c_void;

/// 把 RGB / RGBA 裸像素按 `cfg` 编码成 WebP，返回编码后的字节。
///
/// - `pixels`：紧凑排列的像素，RGB 为 3 字节/像素、RGBA 为 4 字节/像素。
/// - `cfg`：调用方已填好 lossless / quality / method / use_sharp_yuv / near_lossless。
pub fn encode(
    pixels: &[u8],
    has_alpha: bool,
    width: u32,
    height: u32,
    cfg: &WebPConfig,
) -> Result<Vec<u8>, String> {
    unsafe {
        if WebPValidateConfig(cfg) == 0 {
            return Err("WebPConfig 无效".to_string());
        }

        let mut pic = WebPPicture::new().map_err(|_| "WebPPicture 初始化失败".to_string())?;
        pic.use_argb = 1;
        pic.width = width as i32;
        pic.height = height as i32;
        let stride = if has_alpha {
            width as i32 * 4
        } else {
            width as i32 * 3
        };
        let imported = if has_alpha {
            WebPPictureImportRGBA(&mut pic, pixels.as_ptr(), stride)
        } else {
            WebPPictureImportRGB(&mut pic, pixels.as_ptr(), stride)
        };
        if imported == 0 {
            let code = pic.error_code as i32;
            WebPPictureFree(&mut pic);
            return Err(format!("像素导入失败: error_code={code}"));
        }

        let mut writer = std::mem::MaybeUninit::<WebPMemoryWriter>::uninit();
        WebPMemoryWriterInit(writer.as_mut_ptr());
        pic.writer = Some(WebPMemoryWrite);
        pic.custom_ptr = writer.as_mut_ptr() as *mut c_void;

        // WebPEncode 返回 1 表示成功、0 表示失败（与 libwebp 约定一致）。
        let ok = WebPEncode(cfg, &mut pic);
        let mut writer = writer.assume_init();

        let result = if ok != 0 {
            let bytes = std::slice::from_raw_parts(writer.mem, writer.size).to_vec();
            Ok(bytes)
        } else {
            Err(format!("WebP 编码失败: error_code={}", pic.error_code as i32))
        };

        // 先释放 picture 内部缓冲，再释放 writer 持有的输出内存。
        WebPPictureFree(&mut pic);
        WebPMemoryWriterClear(&mut writer);
        result
    }
}
