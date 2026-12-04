package tv.glass.launcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;

import org.junit.Test;

public class LegacyGridBlurTest {

    @Test
    public void blurArgbSpreadsBrightPixelAcrossNeighbours() {
        int[] pixels = {0xff000000, 0xffffffff, 0xff000000};

        LegacyGridBlur.blurArgb(pixels, 3, 1, 1);

        assertEquals(0xff7f7f7f, pixels[0]);
        assertEquals(0xff555555, pixels[1]);
        assertEquals(0xff7f7f7f, pixels[2]);
    }

    @Test
    public void threePassBlurDiffusesBeyondSinglePassKernel() {
        int[] pixels = new int[9];
        for (int i = 0; i < pixels.length; i++) pixels[i] = 0xff000000;
        pixels[4] = 0xffffffff;

        LegacyGridBlur.blurArgb(pixels, 9, 1, 1, 3);

        assertTrue("third pass reaches three pixels from the source",
                (pixels[1] & 0xff) > 0);
        assertTrue("diffusion remains symmetric", pixels[1] == pixels[7]);
    }

    @Test
    public void blurArgbLeavesInputUnchangedForZeroRadius() {
        int[] pixels = {0xff123456};

        LegacyGridBlur.blurArgb(pixels, 1, 1, 0);

        assertEquals(0xff123456, pixels[0]);
    }

    @Test
    public void runningSumMatchesPerPixelWindowAverageExactly() {
        Random rnd = new Random(20261204L);
        int[][] sizes = {{1, 1}, {1, 7}, {9, 1}, {2, 3}, {5, 5}, {17, 4},
                {33, 21}, {64, 36}, {120, 68}, {240, 135}};
        int[] radii = {1, 2, 3, 6, 8, 40};
        for (int[] size : sizes) {
            int w = size[0], h = size[1];
            for (int radius : radii) {
                for (int passes = 1; passes <= 5; passes += 2) {
                    int[] image = new int[w * h];
                    for (int i = 0; i < image.length; i++) image[i] = rnd.nextInt();
                    // Pure white and pure black pixels at the corners test the
                    // channel extremes at the clamped edges.
                    image[0] = 0xffffffff;
                    image[image.length - 1] = 0x00000000;
                    int[] expected = image.clone();
                    int[] actual = image.clone();
                    for (int p = 0; p < passes; p++) referencePass(expected, w, h, radius);

                    LegacyGridBlur.blurArgb(actual, w, h, radius, passes);

                    assertArrayEquals(w + "x" + h + " r" + radius + " x" + passes,
                            expected, actual);
                }
            }
        }
    }

    /** The original per-pixel implementation: averages every channel over the
     *  clamped window around each pixel, rows then columns, in long math. */
    private static void referencePass(int[] pixels, int width, int height, int radius) {
        int[] horizontal = new int[width * height];
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                int from = Math.max(0, x - radius);
                int to = Math.min(width - 1, x + radius);
                horizontal[row + x] = referenceAverage(pixels, row + from, row + to, 1);
            }
        }
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int from = Math.max(0, y - radius);
                int to = Math.min(height - 1, y + radius);
                pixels[y * width + x] = referenceAverage(horizontal, from * width + x,
                        to * width + x, width);
            }
        }
    }

    private static int referenceAverage(int[] pixels, int from, int to, int step) {
        long a = 0, r = 0, g = 0, b = 0;
        int count = 0;
        for (int i = from; i <= to; i += step) {
            int color = pixels[i];
            a += color >>> 24;
            r += (color >>> 16) & 0xff;
            g += (color >>> 8) & 0xff;
            b += color & 0xff;
            count++;
        }
        return ((int) (a / count) << 24)
                | ((int) (r / count) << 16)
                | ((int) (g / count) << 8)
                | (int) (b / count);
    }
}
