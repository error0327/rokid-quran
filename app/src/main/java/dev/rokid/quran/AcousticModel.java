package dev.rokid.quran;

import ai.onnxruntime.*;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;

/** The model returns a CTC token likelihood vector for each 80 ms of incoming audio. */
final class AcousticModel implements AutoCloseable {
  static final int SAMPLES = AcousticFeatures.FRAMES * AcousticFeatures.HOP;
  private final OrtEnvironment env = OrtEnvironment.getEnvironment();
  private final AcousticFeatures frontend;
  private final OrtSession session;
  private final HashMap<String, OnnxTensor> inputs = new HashMap<>();
  private final Map<String, OnnxTensor> initial = new HashMap<>();
  private OrtSession.Result state;

  AcousticModel(Context context) throws Exception {
    frontend = new AcousticFeatures(context.getAssets());
    try (AssetFileDescriptor fd =
            context.getAssets().openFd("acoustic/fastconformer_quran_streaming_int8.onnx");
        FileInputStream file = new FileInputStream(fd.getFileDescriptor());
        OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
      options.setIntraOpNumThreads(2);
      options.setInterOpNumThreads(1);
      options.addConfigEntry("session.intra_op.allow_spinning", "0");
      ByteBuffer model =
          file.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getLength());
      session = env.createSession(model, options);
    }
    try {
      initial.put("cache_last_channel", zeros(1, 17, 70, 512));
      initial.put("cache_last_time", zeros(1, 17, 512, 8));
      initial.put("cache_last_channel_len", scalar(0));
      initial.put("length", scalar(AcousticFeatures.WIDTH));
      reset();
    } catch (OrtException | RuntimeException failure) {
      close();
      throw failure;
    }
  }

  private OnnxTensor zeros(long... shape) throws OrtException {
    int count = 1;
    for (long dimension : shape) count *= (int) dimension;
    return OnnxTensor.createTensor(
        env,
        ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(),
        shape);
  }

  private OnnxTensor scalar(long value) throws OrtException {
    return OnnxTensor.createTensor(env, LongBuffer.wrap(new long[] {value}), new long[] {1});
  }

  void reset() {
    if (state != null) state.close();
    state = null;
    inputs.clear();
    inputs.putAll(initial);
    frontend.reset();
  }

  void feed(short[] samples, AcousticAlignment alignment, long endMs) throws OrtException {
    float[] mel = frontend.transform(samples);
    try (OnnxTensor features =
        OnnxTensor.createTensor(
            env, FloatBuffer.wrap(mel), new long[] {1, 80, AcousticFeatures.WIDTH})) {
      inputs.put("audio_signal", features);
      OrtSession.Result next = session.run(inputs);
      if (state != null) state.close();
      state = next;
      inputs.put("cache_last_channel", tensor("cache_last_channel_next"));
      inputs.put("cache_last_time", tensor("cache_last_time_next"));
      inputs.put("cache_last_channel_len", tensor("cache_last_channel_next_len"));
      FloatBuffer scores = tensor("logprobs").getFloatBuffer();
      int frames = (int) tensor("encoded_lengths").getLongBuffer().get(0);
      for (int i = 0; i < frames; i++)
        alignment.frame(scores, i * 1025, endMs - (frames - i - 1) * 80L);
    }
  }

  private OnnxTensor tensor(String name) {
    return (OnnxTensor) state.get(name).get();
  }

  public void close() throws OrtException {
    if (state != null) state.close();
    initial.values().forEach(OnnxTensor::close);
    session.close();
  }
}
