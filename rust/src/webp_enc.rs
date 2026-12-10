//! Thin WebP encoding wrapper over libwebp-sys 0.14 (bundled libwebp 1.6.0).
//!
//! The `webp` crate 0.3 pins `libwebp-sys` to ^0.9.3 (libwebp 1.3.1), which
//! semver forbids bumping to 0.14. This module calls FFI directly; it is
//! equivalent to `webp::Encoder::encode_advanced`: the caller fills `WebPConfig`,
//! this function assembles `WebPPicture`, imports pixels, calls `WebPEncode` and

use libwebp_sys::{
    WebPConfig, WebPEncode, WebPMemoryWrite, WebPMemoryWriter, WebPMemoryWriterClear,
    WebPMemoryWriterInit, WebPPicture, WebPPictureFree, WebPPictureImportRGB,
    WebPPictureImportRGBA, WebPValidateConfig,
};
use std::ffi::c_void;

/// Encodes packed RGB / RGBA pixels to WebP using `cfg`.
///
/// - `pixels`: tightly packed, 3 bytes per pixel for RGB and 4 for RGBA.
/// - `cfg`: prepared by the caller (lossless / quality / method / sharp_yuv / near_lossless).
pub fn encode(
    pixels: &[u8],
    has_alpha: bool,
    width: u32,
    height: u32,
    cfg: &WebPConfig,
) -> Result<Vec<u8>, String> {
    unsafe {
        if WebPValidateConfig(cfg) == 0 {
            return Err("invalid WebPConfig".to_string());
        }

        let mut pic = WebPPicture::new().map_err(|_| "WebPPicture init failed".to_string())?;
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
            return Err(format!("pixel import failed: error_code={code}"));
        }

        let mut writer = std::mem::MaybeUninit::<WebPMemoryWriter>::uninit();
        WebPMemoryWriterInit(writer.as_mut_ptr());
        pic.writer = Some(WebPMemoryWrite);
        pic.custom_ptr = writer.as_mut_ptr() as *mut c_void;

        // WebPEncode returns 1 on success and 0 on failure (libwebp convention).
        let ok = WebPEncode(cfg, &mut pic);
        let mut writer = writer.assume_init();

        let result = if ok != 0 {
            let bytes = std::slice::from_raw_parts(writer.mem, writer.size).to_vec();
            Ok(bytes)
        } else {
            Err(format!("WebP encode failed: error_code={}", pic.error_code as i32))
        };

        // Free the picture buffers first, then the writer-owned output memory.
        WebPPictureFree(&mut pic);
        WebPMemoryWriterClear(&mut writer);
        result
    }
}
