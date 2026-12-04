package dev.rokid.quran;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.InflaterInputStream;

/** Small overlays of the original printed word shapes, in source-page pixels. */
final class WordInk {
  record Glyph(int x, int y, Bitmap ink) {}

  static final Glyph[] NONE = new Glyph[0];
  private static final String FILE = "word-ink.bin";
  private final AssetManager assets;
  private final int[] offsets;

  WordInk(AssetManager assets, int count) throws IOException {
    this.assets = assets;
    offsets = new int[count];
    try (DataInputStream in = new DataInputStream(new BufferedInputStream(assets.open(FILE)))) {
      if (in.readInt() != count) throw new IOException("Word ink index does not match the mushaf");
      for (int i = 0; i < count; i++) offsets[i] = in.readInt();
    }
  }

  Glyph[] read(int position) throws IOException {
    int offset = offsets[position];
    if (offset == 0) return NONE;
    // Gradle stores .bin assets uncompressed, so AssetInputStream can seek to one word.
    try (InputStream asset = assets.open(FILE, AssetManager.ACCESS_RANDOM)) {
      if (asset.skip(offset) != offset) throw new IOException("Missing word ink");
      try (DataInputStream in = new DataInputStream(new InflaterInputStream(asset))) {
        Glyph[] glyphs = new Glyph[in.readUnsignedByte()];
        for (int i = 0; i < glyphs.length; i++) {
          int x = in.readUnsignedShort(), y = in.readUnsignedShort();
          int width = in.readUnsignedShort(), height = in.readUnsignedShort();
          int stride = (width + 7) / 8;
          byte[] bits = new byte[stride * height];
          in.readFully(bits);
          int[] pixels = new int[width * height];
          for (int row = 0; row < height; row++)
            for (int col = 0; col < width; col++)
              if ((bits[row * stride + col / 8] & (128 >> (col % 8))) != 0)
                pixels[row * width + col] = 0xffffffff;
          glyphs[i] =
              new Glyph(x, y, Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888));
        }
        return glyphs;
      }
    }
  }
}
