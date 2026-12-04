package tv.glass.launcher;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The finished glass atlas (see {@link WallpaperController}), saved next to
 * the wallpaper snapshot so a cold start reads it instead of blurring it
 * again on the UI thread.
 *
 * <p>The file holds the bitmap's raw pixel bytes (exactly what
 * {@code Bitmap.copyPixelsToBuffer} gives, so the round trip is lossless),
 * deflated, behind a header that keys it to one snapshot: the CRC-32 of the
 * snapshot file's bytes, the atlas size and {@link #recipe()}. {@link #read}
 * returns null on any mismatch, missing file or damage, and the caller then
 * builds the atlas from the snapshot as before.
 *
 * <p>Pure Java, so the JVM unit tests cover the keying and every fallback.
 */
final class GlassAtlasFile {
    private GlassAtlasFile() {}

    private static final int MAGIC = 0x474c4154;   // "GLAT"
    /** Bump when the atlas is built differently in a way {@link #recipe()}
     *  does not capture (scaling, region order, the blur itself). */
    private static final int FORMAT = 1;

    /** CRC-32 of a whole file's bytes, the key shared by a snapshot and its atlas. */
    static long crc32(byte[] data, int length) {
        CRC32 crc = new CRC32();
        crc.update(data, 0, length);
        return crc.getValue();
    }

    /** Everything else that shapes the atlas: the file format and the
     *  per-region blur settings in {@link TvGlass}. */
    static int recipe() {
        return Arrays.hashCode(new int[] {
                FORMAT, TvGlass.ATLAS_GAP,
                Arrays.hashCode(TvGlass.SOURCE_DIVISOR),
                Arrays.hashCode(TvGlass.SOURCE_BOX_RADIUS),
                Arrays.hashCode(TvGlass.SOURCE_PASSES)});
    }

    /** Write atomically (temp file, then rename). Returns false, leaving no
     *  file at {@code dest}, if anything fails. */
    static boolean write(File dest, File tmp, long snapshotCrc, int width, int height,
                         byte[] pixels) {
        if (pixels == null || width <= 0 || height <= 0
                || pixels.length != width * height * 4) return false;
        boolean wrote = false;
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new FileOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(recipe());
            out.writeLong(snapshotCrc);
            out.writeInt(width);
            out.writeInt(height);
            out.writeLong(crc32(pixels, pixels.length));
            DeflaterOutputStream z = new DeflaterOutputStream(out, deflater, 64 * 1024);
            z.write(pixels);
            z.finish();
            wrote = true;
        } catch (IOException | OutOfMemoryError | RuntimeException ignored) {
            wrote = false;
        } finally {
            deflater.end();
        }
        if (wrote && tmp.renameTo(dest)) return true;
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        //noinspection ResultOfMethodCallIgnored
        dest.delete();
        return false;
    }

    /** The pixel bytes, or null when the file is missing, damaged, or was
     *  written for a different snapshot, size or recipe. */
    static byte[] read(File file, long snapshotCrc, int width, int height) {
        if (file == null || !file.isFile() || width <= 0 || height <= 0) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new FileInputStream(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != recipe()
                    || in.readLong() != snapshotCrc
                    || in.readInt() != width || in.readInt() != height) return null;
            long pixelCrc = in.readLong();
            byte[] pixels = new byte[width * height * 4];
            try (DataInputStream z = new DataInputStream(new InflaterInputStream(in))) {
                z.readFully(pixels);
                if (z.read() != -1) return null;   // longer than the header says
            }
            return crc32(pixels, pixels.length) == pixelCrc ? pixels : null;
        } catch (IOException | OutOfMemoryError | RuntimeException e) {
            return null;
        }
    }
}
