package dev.rokid.quran;

import com.konovalov.vad.webrtc.VadWebRTC;
import com.konovalov.vad.webrtc.config.FrameSize;
import com.konovalov.vad.webrtc.config.Mode;
import com.konovalov.vad.webrtc.config.SampleRate;

enum MicSensitivity {
  LOW(R.string.sensitivity_low),
  NORMAL(R.string.sensitivity_normal),
  HIGH(R.string.sensitivity_high),
  SUPER_HIGH(R.string.sensitivity_super_high);

  final int label;

  MicSensitivity(int label) {
    this.label = label;
  }

  static MicSensitivity fromLevel(int level) {
    return level >= 0 && level < values().length ? values()[level] : NORMAL;
  }

  static final class Detector implements AutoCloseable {
    static final int FRAME = 320;
    private final MicSensitivity level;
    private final VadWebRTC vad;
    private final short[] boosted = new short[FRAME];
    private float gain = 32f;

    Detector(MicSensitivity level) {
      this.level = level;
      vad =
          new VadWebRTC(
              SampleRate.SAMPLE_RATE_16K,
              FrameSize.FRAME_SIZE_320,
              level == LOW ? Mode.AGGRESSIVE : Mode.NORMAL,
              40,
              180);
    }

    boolean detect(short[] frame) {
      if (level == HIGH) {
        for (int i = 0; i < frame.length; i++)
          boosted[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, 2 * frame[i]));
        return vad.isSpeech(boosted);
      }
      if (level == SUPER_HIGH) {
        int peak = 1;
        for (short sample : frame) peak = Math.max(peak, Math.abs((int) sample));
        // Reduce gain immediately for a nearby voice, recover by at most 1 dB per frame.
        gain = Math.min(Math.max(1f, Math.min(32f, 16384f / peak)), gain * 1.122f);
        if (gain > 1f)
          for (int i = 0; i < frame.length; i++) frame[i] = (short) Math.round(frame[i] * gain);
      }
      return vad.isSpeech(frame);
    }

    @Override
    public void close() {
      vad.close();
    }
  }
}
