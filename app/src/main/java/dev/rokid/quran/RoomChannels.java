package dev.rokid.quran;

import java.util.Arrays;

/** The room-channel mix used by Rokid Smart, adapted for the Quran recognizer. */
final class RoomChannels {
  static final int COUNT = 4;
  static final int FRAME = 320; // 20 ms at 16 kHz
  private static final int[] ROOM_FIRST = {1, 2, 3, 0};
  private final double[] sum = new double[COUNT],
      power = new double[COUNT],
      weight = new double[COUNT];
  private final int[] polarity = {1, 1, 1, 1};
  private int reference = 1;

  int mix(short[] interleaved, short[] mono) {
    Arrays.fill(sum, 0);
    Arrays.fill(power, 0);
    Arrays.fill(weight, 0);
    for (int i = 0; i < FRAME; i++) {
      for (int ch = 0; ch < COUNT; ch++) {
        double s = interleaved[i * COUNT + ch];
        sum[ch] += s;
        power[ch] += s * s;
      }
    }
    for (int ch = 0; ch < COUNT; ch++) power[ch] -= sum[ch] * sum[ch] / FRAME;
    for (int ch = 1; ch < COUNT; ch++) if (power[ch] > 4 * power[reference]) reference = ch;
    if (power[reference] <= 0) {
      boolean wearerOnly = power[0] > 0;
      for (int i = 0; i < FRAME; i++) mono[i] = wearerOnly ? interleaved[i * COUNT] : 0;
      return wearerOnly ? 1 : 0;
    }
    double total = 0;
    int contributing = 0;
    for (int ch : ROOM_FIRST) {
      if (power[ch] <= 0 || duplicate(interleaved, ch)) continue;
      if (ch != reference) {
        double cross = -sum[ch] * sum[reference] / FRAME;
        for (int i = 0; i < FRAME; i++)
          cross += (double) interleaved[i * COUNT + ch] * interleaved[i * COUNT + reference];
        double threshold = .7 * Math.sqrt(power[ch] * power[reference]);
        if (cross > threshold) polarity[ch] = polarity[reference];
        if (cross < -threshold) polarity[ch] = -polarity[reference];
      }
      // Cap the wearer's contribution to the level of a room channel.
      double balance = ch == 0 ? Math.min(1, Math.sqrt(power[reference] / power[0])) : 1;
      weight[ch] = balance * polarity[ch];
      total += balance;
      contributing++;
    }
    for (int i = 0; i < FRAME; i++) {
      double sample = 0;
      for (int ch = 0; ch < COUNT; ch++) sample += interleaved[i * COUNT + ch] * weight[ch];
      mono[i] =
          (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(sample / total)));
    }
    return contributing;
  }

  private boolean duplicate(short[] input, int channel) {
    for (int other = 0; other < COUNT; other++) {
      if (weight[other] == 0 || power[other] != power[channel]) continue;
      int i = 0;
      while (i < FRAME && input[i * COUNT + other] == input[i * COUNT + channel]) i++;
      if (i == FRAME) return true;
    }
    return false;
  }
}
