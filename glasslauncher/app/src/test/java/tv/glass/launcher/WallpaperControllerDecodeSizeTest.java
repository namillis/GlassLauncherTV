package tv.glass.launcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * JVM tests for the slideshow decode sizing in {@link WallpaperController}:
 * the cover size a photo decodes to, and which EXIF orientations turn it a
 * quarter turn.
 */
public class WallpaperControllerDecodeSizeTest {

    @Test public void coverSize_landscapePhotoShrinksToCoverTheScreen() {
        // 3000x2000 on 1080p: width governs, 1920x1280 covers the screen.
        assertArrayEquals(new int[]{1920, 1280},
                WallpaperController.coverSize(3000, 2000, 1920, 1080));
    }

    @Test public void coverSize_heightGovernsForWidePhotos() {
        // 8000x2000 panorama: height governs, width keeps the aspect.
        assertArrayEquals(new int[]{4320, 1080},
                WallpaperController.coverSize(8000, 2000, 1920, 1080));
    }

    @Test public void coverSize_neverUpscales() {
        assertArrayEquals(new int[]{1280, 720},
                WallpaperController.coverSize(1280, 720, 1920, 1080));
        assertArrayEquals(new int[]{1920, 1080},
                WallpaperController.coverSize(1920, 1080, 1920, 1080));
    }

    @Test public void coverSize_badInputIsReturnedAsIs() {
        assertArrayEquals(new int[]{0, 0}, WallpaperController.coverSize(0, 0, 1920, 1080));
        assertArrayEquals(new int[]{3000, 2000}, WallpaperController.coverSize(3000, 2000, 0, 0));
    }

    @Test public void exifSwapsAxes_onlyForQuarterTurns() {
        assertTrue(WallpaperController.exifSwapsAxes(android.media.ExifInterface.ORIENTATION_ROTATE_90));
        assertTrue(WallpaperController.exifSwapsAxes(android.media.ExifInterface.ORIENTATION_ROTATE_270));
        assertTrue(WallpaperController.exifSwapsAxes(android.media.ExifInterface.ORIENTATION_TRANSPOSE));
        assertTrue(WallpaperController.exifSwapsAxes(android.media.ExifInterface.ORIENTATION_TRANSVERSE));
        assertFalse(WallpaperController.exifSwapsAxes(android.media.ExifInterface.ORIENTATION_NORMAL));
        assertFalse(WallpaperController.exifSwapsAxes(android.media.ExifInterface.ORIENTATION_ROTATE_180));
        assertFalse(WallpaperController.exifSwapsAxes(android.media.ExifInterface.ORIENTATION_UNDEFINED));
    }
}
