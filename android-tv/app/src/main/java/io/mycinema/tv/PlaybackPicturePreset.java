package io.mycinema.tv;

/**
 * Lightweight reversible picture presets and aspect-ratio modes for mpv.
 * Experimental HDR-to-SDR tone mapping stays disabled by default until opted in.
 */
enum PlaybackPicturePreset {
    STANDARD("standard", "标准（默认）", 0, 0, 0, 0),
    CINEMA("cinema", "影院柔和", 0, 4, 2, 4),
    BRIGHT("bright", "暗部提亮", 6, 0, 8, 0),
    VIVID("vivid", "鲜明通透", 0, 8, 0, 10);

    enum AspectMode {
        AUTO("auto", "保持比例（默认）", "-1", 0.0),
        FILL("fill", "裁切铺满", "-1", 1.0),
        RATIO_16_9("16_9", "16:9", "16:9", 0.0),
        RATIO_4_3("4_3", "4:3", "4:3", 0.0);

        final String key, label, mpvAspect;
        final double mpvPanscan;

        AspectMode(String key, String label, String mpvAspect, double mpvPanscan) {
            this.key = key;
            this.label = label;
            this.mpvAspect = mpvAspect;
            this.mpvPanscan = mpvPanscan;
        }

        static AspectMode fromKey(String key) {
            for (AspectMode mode : values()) {
                if (mode.key.equals(key)) return mode;
            }
            return AUTO;
        }
    }

    final String key, label;
    final int brightness, contrast, gamma, saturation;

    PlaybackPicturePreset(String key, String label, int brightness, int contrast, int gamma, int saturation) {
        this.key = key;
        this.label = label;
        this.brightness = brightness;
        this.contrast = contrast;
        this.gamma = gamma;
        this.saturation = saturation;
    }

    static PlaybackPicturePreset fromKey(String key) {
        for (PlaybackPicturePreset preset : values()) {
            if (preset.key.equals(key)) return preset;
        }
        return STANDARD;
    }
}
