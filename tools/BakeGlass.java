import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import javax.imageio.ImageIO;

/**
 * Desktop only. Run from the project root with a JDK 17+ source-file launcher.
 * This is the complete static light field. No image assets, screen captures or fonts are read.
 * The circular focus light and app-specific shading stay live in ArcRenderer.
 */
public final class BakeGlass {
    private static final Path OUT = Path.of("quicklaunch", "src", "main", "res", "drawable-nodpi");
    // Kept in sync with ArcGeometry. The Android tests check dimensions and arc coverage.
    private static final float SIDE = 480f, CX = 253.856406f, CY = 248f, RADIUS = 156f, HALF = 54f;
    private static final float FIRST = 30f, STEP = 34f, MARGIN = 87f;

    private enum Finish {
        SOFT("soft", .215f, .52f, .72f),
        NORMAL("normal", .325f, .86f, .94f),
        HIGH("high", .63f, 1.05f, 1.20f),
        CLASSIC("classic", 0f, 1f, 1f);

        final String id;
        final float opacity, light, cast;

        Finish(String id, float opacity, float light, float cast) {
            this.id = id;
            this.opacity = opacity;
            this.light = light;
            this.cast = cast;
        }
    }

    private static float x(float degrees) {
        return CX + RADIUS * (float) StrictMath.cos(StrictMath.toRadians(degrees));
    }

    private static float y(float degrees) {
        return CY + RADIUS * (float) StrictMath.sin(StrictMath.toRadians(degrees));
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(value, 1f));
    }

    private static float smooth(float value) {
        float t = clamp(value);
        return t * t * (3f - 2f * t);
    }

    private static int channel(int a, int b, int shift, float f) {
        int start = (a >>> shift) & 255;
        return Math.round(start + (((b >>> shift) & 255) - start) * f);
    }

    private static int mix(int a, int b, float f) {
        return (channel(a, b, 16, f) << 16) | (channel(a, b, 8, f) << 8) | channel(a, b, 0, f);
    }

    private static final class Layer {
        float a, r, g, b;

        void clear() { a = r = g = b = 0; }

        void over(int color, float alpha) {
            if (alpha <= 0f) return;
            float left = 1f - alpha;
            a = alpha + a * left;
            r = ((color >>> 16) & 255) * alpha + r * left;
            g = ((color >>> 8) & 255) * alpha + g * left;
            b = (color & 255) * alpha + b * left;
        }

        // Add radiance only to the existing premultiplied color. Keep glass transmittance intact.
        void specular(float amount) {
            r += (255f*a-r)*amount;
            g += (255f*a-g)*amount;
            b += (255f*a-b)*amount;
        }

        int color(float coverage, float shadow) {
            // Premultiplied interpolation at the silhouette. #24334B only outside the shell.
            float shade = (1f - coverage) * shadow;
            float alpha = a * coverage + shade;
            if (alpha < .002f) return 0;
            return (Math.round(alpha * 255) << 24)
                | (Math.round((r * coverage + 36f * shade) / alpha) << 16)
                | (Math.round((g * coverage + 51f * shade) / alpha) << 8)
                | Math.round((b * coverage + 75f * shade) / alpha);
        }
    }

    // 0.1.2 normal finish. Adapt its lighting, two shadow layers and rim to the new outline.
    private static int classic(Layer rgb, float cx, float cy, float dx, float dy, float ell,
                               int n, float sx, float sy, float ex, float ey) {
        float s = HALF - ell, coverage = clamp(.5f + s);
        rgb.over(0, .12f * (1f - smooth((ell - (HALF - 16f)) / 46f)));
        float ry = cy - 3f;
        float r = n == 1 || cx*sy > ry*sx ? -1f : cx*ey < ry*ex ? -2f
            : Math.max(.01f, (float)Math.sqrt(cx*cx + ry*ry));
        float shX = cx - (r == -1f ? sx : r == -2f ? ex : cx * RADIUS / r);
        float shY = ry - (r == -1f ? sy : r == -2f ? ey : ry * RADIUS / r);
        float shadow = (float)Math.sqrt(shX*shX + shY*shY);
        rgb.over(0, .24f * (1f - smooth((shadow - HALF) / 8f)) * (1f - smooth(s / 3f)));
        if (coverage > 0f) {
            float x = cx + CX - 240f, y = cy + CY - 240f;
            float t = clamp(((x + 50f)*190f + (y - 18f)*210f) / 80200f);
            float f = t < .5f ? t*2f : (t-.5f)*2f;
            int base = t < .5f ? mix(0x535662, 0x30323a, f) : mix(0x30323a, 0x1d1f25, f);
            rgb.over(base,(t < .5f ? .62f + .10f*f : .72f + .04f*f) * coverage);
            float rx = (x - 2f) / 217f, rf = (y - 42f) / 143f;
            rgb.over(0xf4f7ff, .13f * Math.max(0f,1f - (float)Math.sqrt(rx*rx + rf*rf)) * coverage);
            float u = clamp(.5f + .5f*(-.46f*dx - .888f*dy) / Math.max(.001f,ell));
            rgb.over(0x080a10, .16f*(1f-u)*(1f-u)*(1f-smooth(s/5f))*coverage);
            float rim = (.05f + .22f*u*u)*(1f-smooth(s/1.5f)) + .05f*u*(1f-smooth(s/4f));
            rgb.over(0xffffff,rim*coverage);
            // Two soft grazing reflections follow the continuous normal, strongest top left.
            // The base, cast shadow, alpha, selected-slot light and icon material do not change.
            if (s >= 0f && s < 6.5f) {
                float back = 1f - u;
                float reflection = .036f + .392f*u*u*u + .155f*back*back*back*back;
                float lobe = .69f*(1f-smooth((s-.38f)/2.65f)) + .31f*(1f-smooth(s/6.5f));
                rgb.specular(reflection*lobe*coverage);
            }
        }
        return rgb.color(1f,0f);
    }

    private static BufferedImage raster(int n, Finish material) {
        float end = FIRST + STEP * (n - 1);
        float sx = x(FIRST) - CX, sy = y(FIRST) - CY;
        float ex = x(end) - CX, ey = y(end) - CY;
        float left = CX + ex - MARGIN, top = CY + sy - MARGIN;
        int w = (int) Math.ceil(SIDE - left), h = (int) Math.ceil(SIDE - top);
        float pitchX = (SIDE - left) / w, pitchY = (SIDE - top) / h;
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Layer rgb = new Layer();
        for (int y = 0; y < h; y++) {
            float cy = top + (y + .5f) * pitchY - CY;
            for (int x = 0; x < w; x++) {
                float cx = left + (x + .5f) * pitchX - CX;
                float dx, dy;
                // Project to one continuous centreline with two round ends.
                if (n == 1 || cx * sy > cy * sx) {
                    dx = cx - sx;
                    dy = cy - sy;
                } else if (cx * ey < cy * ex) {
                    dx = cx - ex;
                    dy = cy - ey;
                } else {
                    float r = Math.max(.01f, (float) Math.sqrt(cx * cx + cy * cy));
                    dx = cx - cx * RADIUS / r;
                    dy = cy - cy * RADIUS / r;
                }
                float ell = (float) Math.sqrt(dx * dx + dy * dy);
                float s = HALF - ell;
                if (s < -30f) continue;
                rgb.clear();
                if (material == Finish.CLASSIC) {
                    image.setRGB(x, y, classic(rgb,cx,cy,dx,dy,ell,n,sx,sy,ex,ey));
                    continue;
                }
                float coverage = clamp(.5f + s);
                float shadow = 0f;
                if (coverage < 1f) {
                    float d = -s - 3.5f * dy / ell;
                    shadow = material.cast * (.10f * (1f - smooth((d + 2f) / 24f))
                        + .15f * (1f - smooth((d + 3f) / 12f)));
                }
                if (coverage > 0f) {
                    float depth = smooth((.46f * cx + .888f * cy - 58f) / 174f);
                    rgb.over(mix(0xfffefd, 0xe4ebf5, depth), material.opacity + .06f * (1f - depth));
                    float rx = (cx - 24f) / 215f, ry = (cy - 58f) / 157f;
                    rgb.over(0xffffff, .13f * material.light * smooth(1f - rx * rx - ry * ry));
                    if (s < 12f) {
                        float u = clamp(.5f - .5f * (.46f * dx + .888f * dy) / ell);
                        float broad = 1f - smooth(s / 12f);
                        float fine = 1f - smooth(s / 3.5f);
                        float back = 1f - u;
                        rgb.over(0x9fb1c9, .25f * back * back * broad);
                        rgb.over(0xffffff, material.light * ((.026f + .17f * u) * broad
                            + (.075f + .27f * u * u) * fine));
                    }
                }
                image.setRGB(x, y, rgb.color(coverage, shadow));
            }
        }
        return image;
    }

    private static void run(boolean write) throws IOException {
        if (!Files.isRegularFile(Path.of("quicklaunch", "src", "main", "AndroidManifest.xml"))
                || !Files.isRegularFile(Path.of("tools", "BakeGlass.java"))) {
            throw new IOException("Run from the BetterMiWatch project root");
        }
        if (write) Files.createDirectories(OUT);
        ImageIO.setUseCache(false);
        for (Finish material : Finish.values()) {
            for (int n = 1; n <= 3; n++) {
                BufferedImage generated = raster(n, material);
                Path target = OUT.resolve("glass_" + material.id + "_" + n + ".png");
                if (write) {
                    // Avoid overwriting any local modifications. Only create missing files.
                    if (!Files.exists(target)) {
                        ByteArrayOutputStream data = new ByteArrayOutputStream();
                        if (!ImageIO.write(generated, "png", data)) throw new IOException("No PNG encoder");
                        Files.write(target, data.toByteArray(), StandardOpenOption.CREATE_NEW);
                    }
                }
                BufferedImage actual = ImageIO.read(target.toFile());
                int w = generated.getWidth(), h = generated.getHeight();
                if (actual == null || w != actual.getWidth() || h != actual.getHeight()
                        || !Arrays.equals(generated.getRGB(0, 0, w, h, null, 0, w),
                                          actual.getRGB(0, 0, w, h, null, 0, w))) {
                    throw new IOException("Unexpected texture (original kept): " + target);
                }
                System.out.println("Verified " + target.getFileName() + " " + w + "x" + h
                    + " " + Files.size(target) + " bytes");
            }
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length > 1 || (args.length == 1 && !"--write".equals(args[0]))) {
            throw new IllegalArgumentException("Usage: java tools/BakeGlass.java [--write]");
        }
        run(args.length == 1);
    }
}
