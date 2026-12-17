//! Re-exports headless data models from `ytm-core` plus desktop `egui` helpers.

pub use ytm_core::model::*;

pub trait ThumbUv {
    /// UV rect that shows a centred square of this image, trimming the letterboxing of
    /// 4:3 video thumbnails and the sides of 16:9 ones.
    fn square_uv(&self) -> egui::Rect;

    /// UV rect of the centered 16:9 part of an image `width × height` pixels, from its own
    /// shape: a 4:3 video thumbnail loses its letterbox bars (the middle 75%), a 3:2 one
    /// its middle 84%, a square cover its top and bottom, a wider image its sides. Never
    /// stretched.
    fn wide_uv_for(width: u32, height: u32) -> egui::Rect {
        use egui::{Rect, pos2};
        const TARGET: f32 = 16.0 / 9.0;
        let ratio = if width > 0 && height > 0 { width as f32 / height as f32 } else { TARGET };
        if ratio > TARGET {
            let w = TARGET / ratio;
            Rect::from_min_max(pos2(0.5 - w / 2.0, 0.0), pos2(0.5 + w / 2.0, 1.0))
        } else {
            let h = ratio / TARGET;
            Rect::from_min_max(pos2(0.0, 0.5 - h / 2.0), pos2(1.0, 0.5 + h / 2.0))
        }
    }

    /// [`ThumbUv::wide_uv_for`] using this thumbnail's listed pixel dimensions.
    fn wide_uv(&self) -> egui::Rect;
}

impl ThumbUv for Thumb {
    fn square_uv(&self) -> egui::Rect {
        use egui::{Rect, pos2};
        let ratio = if self.height > 0 { self.width as f32 / self.height as f32 } else { 1.0 };
        if ratio > 1.6 {
            let w = 1.0 / ratio;
            Rect::from_min_max(pos2(0.5 - w / 2.0, 0.0), pos2(0.5 + w / 2.0, 1.0))
        } else if ratio > 1.2 {
            // 16:9 picture inside a 4:3 frame: content is the middle 75% vertically.
            let w = 0.75 / ratio;
            Rect::from_min_max(pos2(0.5 - w / 2.0, 0.125), pos2(0.5 + w / 2.0, 0.875))
        } else {
            Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0))
        }
    }

    fn wide_uv(&self) -> egui::Rect {
        Self::wide_uv_for(self.width, self.height)
    }
}

#[cfg(test)]
mod uv_tests {
    use super::{Thumb, ThumbUv};

    #[test]
    fn wide_uv_is_an_exact_centered_16_9_crop() {
        let shown = |w: u32, h: u32| {
            let uv = Thumb::wide_uv_for(w, h);
            assert!((uv.center().x - 0.5).abs() < 1e-4 && (uv.center().y - 0.5).abs() < 1e-4, "{w}x{h} off center");
            assert!(uv.min.x >= 0.0 && uv.min.y >= 0.0 && uv.max.x <= 1.0 && uv.max.y <= 1.0, "{w}x{h} outside the image");
            let (pw, ph) = (uv.width() * w as f32, uv.height() * h as f32);
            assert!((pw / ph - 16.0 / 9.0).abs() < 1e-3, "{w}x{h} shows {pw}x{ph}");
            uv
        };
        let hd = shown(1280, 720);
        assert!((hd.width() - 1.0).abs() < 1e-4 && (hd.height() - 1.0).abs() < 1e-4);
        let hq = shown(480, 360);
        assert!((hq.width() - 1.0).abs() < 1e-4);
        assert!((hq.min.y - 0.125).abs() < 1e-4 && (hq.max.y - 0.875).abs() < 1e-4);
        let three_two = shown(600, 400);
        assert!((three_two.width() - 1.0).abs() < 1e-4);
        assert!((three_two.height() - 27.0 / 32.0).abs() < 1e-4);
        let sq = shown(544, 544);
        assert!((sq.width() - 1.0).abs() < 1e-4);
        assert!((sq.height() - 9.0 / 16.0).abs() < 1e-4);
        let banner = shown(1440, 600);
        assert!((banner.height() - 1.0).abs() < 1e-4 && banner.width() < 1.0);
        assert_eq!(Thumb::wide_uv_for(0, 0), Thumb::wide_uv_for(16, 9));
    }
}
