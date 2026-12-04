package tv.glass.launcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Random;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The saved glass atlas is used only for the snapshot it was built from;
 *  every other case reads as "missing" so the caller rebuilds it. */
public class GlassAtlasFileTest {

    @Rule public TemporaryFolder dir = new TemporaryFolder();

    private static final int W = 48, H = 31;
    private static final long CRC = 0x1234abcdL;

    private File atlas() {
        return new File(dir.getRoot(), "wallpaper.atlas");
    }

    private File tmp() {
        return new File(dir.getRoot(), "wallpaper.atlas.tmp");
    }

    private static byte[] pixels(int w, int h) {
        byte[] px = new byte[w * h * 4];
        new Random(7).nextBytes(px);
        return px;
    }

    @Test public void roundTripIsLossless() {
        byte[] px = pixels(W, H);
        assertTrue(GlassAtlasFile.write(atlas(), tmp(), CRC, W, H, px));
        assertFalse("temp file is renamed away", tmp().exists());

        assertArrayEquals(px, GlassAtlasFile.read(atlas(), CRC, W, H));
    }

    @Test public void missingFileFallsBack() {
        assertNull(GlassAtlasFile.read(atlas(), CRC, W, H));
    }

    @Test public void atlasForAnotherSnapshotFallsBack() {
        GlassAtlasFile.write(atlas(), tmp(), CRC, W, H, pixels(W, H));

        assertNull(GlassAtlasFile.read(atlas(), CRC + 1, W, H));
    }

    @Test public void atlasForAnotherScreenSizeFallsBack() {
        GlassAtlasFile.write(atlas(), tmp(), CRC, W, H, pixels(W, H));

        assertNull(GlassAtlasFile.read(atlas(), CRC, W + 1, H));
        assertNull(GlassAtlasFile.read(atlas(), CRC, W, H - 1));
    }

    @Test public void truncatedFileFallsBack() throws IOException {
        GlassAtlasFile.write(atlas(), tmp(), CRC, W, H, pixels(W, H));
        try (RandomAccessFile f = new RandomAccessFile(atlas(), "rw")) {
            f.setLength(f.length() - 10);
        }

        assertNull(GlassAtlasFile.read(atlas(), CRC, W, H));
    }

    @Test public void damagedPixelsFallBack() throws IOException {
        GlassAtlasFile.write(atlas(), tmp(), CRC, W, H, pixels(W, H));
        byte[] file = Files.readAllBytes(atlas().toPath());
        file[file.length - 20] ^= 0x5a;
        Files.write(atlas().toPath(), file);

        assertNull(GlassAtlasFile.read(atlas(), CRC, W, H));
    }

    @Test public void garbageFileFallsBack() throws IOException {
        Files.write(atlas().toPath(), new byte[] {1, 2, 3, 4, 5});

        assertNull(GlassAtlasFile.read(atlas(), CRC, W, H));
    }

    @Test public void wrongPixelCountIsNotWritten() {
        assertFalse(GlassAtlasFile.write(atlas(), tmp(), CRC, W, H, pixels(W, H - 1)));
        assertFalse(atlas().exists());
        assertFalse(tmp().exists());
    }

    @Test public void snapshotKeyIsTheCrcOfItsBytes() {
        byte[] a = {10, 20, 30, 40};
        byte[] b = {10, 20, 30, 41};

        assertNotEquals(GlassAtlasFile.crc32(a, a.length), GlassAtlasFile.crc32(b, b.length));
        assertTrue(GlassAtlasFile.crc32(a, a.length) == GlassAtlasFile.crc32(a.clone(), 4));
    }
}
