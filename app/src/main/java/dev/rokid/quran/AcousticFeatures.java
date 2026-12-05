package dev.rokid.quran;

import android.content.res.AssetManager;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/** Streaming frontend for Tilawi's 16 kHz, 80-channel FastConformer. */
final class AcousticFeatures {
  static final int FRAMES = 56, HOP = 160, HISTORY = 9, WIDTH = HISTORY + FRAMES;
  private final float[] wave = new float[512], real = new float[512], imag = new float[512];
  private final float[] hann = new float[400], cosine = new float[256], sine = new float[256];
  private final int[] reverse = new int[512], low = new int[80], high = new int[80];
  private final float[] bank = new float[80 * 257];
  private final double[] mean = new double[80], m2 = new double[80];
  private final double[] priorMean = new double[80], priorVariance = new double[80];
  private final float[] features = new float[80 * WIDTH];
  private int frames;
  private float previousSample;

  AcousticFeatures(AssetManager assets) throws Exception {
    try (InputStream input = assets.open("acoustic/mel_basis_80x257.bin")) {
      ByteBuffer.wrap(read(input)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(bank);
    }
    JSONObject config;
    try (InputStream input = assets.open("acoustic/streaming_config.json")) {
      config =
          new JSONObject(new String(read(input), StandardCharsets.UTF_8)).getJSONObject("frontend");
    }
    for (int k = 0; k < 80; k++) {
      priorMean[k] = config.getJSONArray("welford_prior_mean").getDouble(k);
      priorVariance[k] = config.getJSONArray("welford_prior_var").getDouble(k);
      while (low[k] < 257 && bank[k * 257 + low[k]] == 0) low[k]++;
      high[k] = 257;
      while (high[k] > low[k] && bank[k * 257 + high[k] - 1] == 0) high[k]--;
    }
    for (int i = 0; i < 512; i++) reverse[i] = Integer.reverse(i) >>> 23;
    for (int i = 0; i < 400; i++) hann[i] = (float) (.5 - .5 * Math.cos(2 * Math.PI * i / 399));
    for (int i = 0; i < 256; i++) {
      cosine[i] = (float) Math.cos(-2 * Math.PI * i / 512);
      sine[i] = (float) Math.sin(-2 * Math.PI * i / 512);
    }
    reset();
  }

  static byte[] read(InputStream input) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] block = new byte[8192];
    for (int n; (n = input.read(block)) != -1; ) output.write(block, 0, n);
    return output.toByteArray();
  }

  void reset() {
    frames = 50;
    previousSample = 0;
    java.util.Arrays.fill(wave, 0);
    java.util.Arrays.fill(features, 0);
    for (int k = 0; k < 80; k++) {
      mean[k] = priorMean[k];
      m2[k] = frames * priorVariance[k];
    }
  }

  float[] transform(short[] samples) {
    for (int k = 0; k < 80; k++)
      System.arraycopy(features, k * WIDTH + FRAMES, features, k * WIDTH, HISTORY);
    for (int f = 0; f < FRAMES; f++) {
      System.arraycopy(wave, HOP, wave, 0, wave.length - HOP);
      for (int j = 0; j < HOP; j++) {
        float sample = samples[f * HOP + j] / 32768f;
        wave[512 - HOP + j] = sample - .97f * previousSample;
        previousSample = sample;
      }
      // Bit-reversed input to the 512-point radix-2 FFT, with a centered Hann window.
      for (int i = 0; i < 512; i++) {
        real[reverse[i]] = i >= 56 && i < 456 ? wave[i] * hann[i - 56] : 0;
        imag[i] = 0;
      }
      for (int size = 2; size <= 512; size *= 2) {
        int half = size / 2;
        for (int i = 0; i < 512; i += size)
          for (int j = 0; j < half; j++) {
            int a = i + j, b = a + half, w = j * 512 / size;
            float r = real[b] * cosine[w] - imag[b] * sine[w];
            float im = real[b] * sine[w] + imag[b] * cosine[w];
            real[b] = real[a] - r;
            imag[b] = imag[a] - im;
            real[a] += r;
            imag[a] += im;
          }
      }
      for (int j = 0; j < 257; j++) real[j] = real[j] * real[j] + imag[j] * imag[j];
      frames++;
      for (int k = 0; k < 80; k++) {
        double power = 5.960464477539063e-8;
        for (int j = low[k]; j < high[k]; j++) power += real[j] * bank[k * 257 + j];
        double mel = Math.log(power), delta = mel - mean[k];
        mean[k] += delta / frames;
        m2[k] += delta * (mel - mean[k]);
        features[k * WIDTH + HISTORY + f] =
            (float) ((mel - mean[k]) / (Math.sqrt(m2[k] / frames) + 1e-5));
      }
    }
    return features;
  }
}
