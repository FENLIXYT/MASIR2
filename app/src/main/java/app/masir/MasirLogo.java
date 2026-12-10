package app.masir;
import android.graphics.Path;
/**
 * MASIR wordmark as vector outlines (Montserrat ExtraBold, SIL OFL 1.1), one Path per letter.
 * Design box: 4759 x 1000 units, y down, cap height = 1000. Generated data; do not edit by hand.
 */
final class MasirLogo {
    private MasirLogo() { }
    static final float W = 4759.3f, H = 1000f;
    /** Left / right ink edge of each letter in design units (M A S I R). */
    static final float[] LEFT = {0.0f, 1247.9f, 2430.7f, 3405.0f, 3837.9f};
    static final float[] RIGHT = {1162.9f, 2410.7f, 3295.0f, 3687.9f, 4759.3f};

    // op codes: 0 move, 1 line, 2 quad, 4 close
    private static final float[] G_M = {
        0, 0f, 1000f, 1, 0f, 0f, 1, 232.9f, 0f, 1, 647.1f, 680f, 1, 524.3f, 680f, 1, 927.1f, 0f, 1, 1160f, 0f,
        1, 1162.9f, 1000f, 1, 902.9f, 1000f, 1, 900f, 395.7f, 1, 944.3f, 395.7f, 1, 642.9f, 901.4f,
        1, 517.1f, 901.4f, 1, 207.1f, 395.7f, 1, 261.4f, 395.7f, 1, 261.4f, 1000f, 4
    };

    private static final float[] G_A = {
        0, 1247.9f, 1000f, 1, 1689.3f, 0f, 1, 1967.9f, 0f, 1, 2410.7f, 1000f, 1, 2116.4f, 1000f,
        1, 1770.7f, 138.6f, 1, 1882.1f, 138.6f, 1, 1536.4f, 1000f, 4, 0, 1489.3f, 805.7f, 1, 1562.1f, 597.1f,
        1, 2050.7f, 597.1f, 1, 2123.6f, 805.7f, 4
    };

    private static final float[] G_S = {
        0, 2852.1f, 1020f, 2, 2729.3f, 1020f, 2615.7f, 989.3f, 2, 2502.1f, 958.6f, 2430.7f, 910f,
        1, 2523.6f, 701.4f, 2, 2590.7f, 744.3f, 2678.6f, 772.1f, 2, 2766.4f, 800f, 2853.6f, 800f,
        2, 2912.1f, 800f, 2947.9f, 789.3f, 2, 2983.6f, 778.6f, 3000f, 760.7f,
        2, 3016.4f, 742.9f, 3016.4f, 718.6f, 2, 3016.4f, 684.3f, 2985f, 664.3f,
        2, 2953.6f, 644.3f, 2903.6f, 631.4f, 2, 2853.6f, 618.6f, 2792.9f, 605.7f,
        2, 2732.1f, 592.9f, 2671.4f, 572.9f, 2, 2610.7f, 552.9f, 2560.7f, 520.7f,
        2, 2510.7f, 488.6f, 2479.3f, 436.4f, 2, 2447.9f, 384.3f, 2447.9f, 304.3f,
        2, 2447.9f, 214.3f, 2497.1f, 141.4f, 2, 2546.4f, 68.6f, 2645f, 24.3f, 2, 2743.6f, -20f, 2890.7f, -20f,
        2, 2989.3f, -20f, 3084.3f, 2.1f, 2, 3179.3f, 24.3f, 3253.6f, 67.1f, 1, 3166.4f, 277.1f,
        2, 3095f, 238.6f, 3025f, 219.3f, 2, 2955f, 200f, 2889.3f, 200f, 2, 2830.7f, 200f, 2795f, 212.1f,
        2, 2759.3f, 224.3f, 2743.6f, 244.3f, 2, 2727.9f, 264.3f, 2727.9f, 290f,
        2, 2727.9f, 322.9f, 2758.6f, 342.1f, 2, 2789.3f, 361.4f, 2840f, 373.6f,
        2, 2890.7f, 385.7f, 2951.4f, 398.6f, 2, 3012.1f, 411.4f, 3072.9f, 430.7f,
        2, 3133.6f, 450f, 3183.6f, 482.1f, 2, 3233.6f, 514.3f, 3264.3f, 566.4f,
        2, 3295f, 618.6f, 3295f, 697.1f, 2, 3295f, 784.3f, 3245.7f, 857.9f,
        2, 3196.4f, 931.4f, 3098.6f, 975.7f, 2, 3000.7f, 1020f, 2852.1f, 1020f, 4
    };

    private static final float[] G_I = {
        0, 3405f, 1000f, 1, 3405f, 0f, 1, 3687.9f, 0f, 1, 3687.9f, 1000f, 4
    };

    private static final float[] G_R = {
        0, 3837.9f, 1000f, 1, 3837.9f, 0f, 1, 4285f, 0f, 2, 4503.6f, 0f, 4621.4f, 99.3f,
        2, 4739.3f, 198.6f, 4739.3f, 370f, 2, 4739.3f, 482.9f, 4685f, 565f,
        2, 4630.7f, 647.1f, 4531.4f, 690.7f, 2, 4432.1f, 734.3f, 4295f, 734.3f, 1, 3995f, 734.3f,
        1, 4120.7f, 615.7f, 1, 4120.7f, 1000f, 4, 0, 4456.4f, 1000f, 1, 4207.9f, 635.7f, 1, 4509.3f, 635.7f,
        1, 4759.3f, 1000f, 4, 0, 4120.7f, 645.7f, 1, 3995f, 515.7f, 1, 4277.9f, 515.7f,
        2, 4366.4f, 515.7f, 4410f, 477.1f, 2, 4453.6f, 438.6f, 4453.6f, 370f, 2, 4453.6f, 300f, 4410f, 261.4f,
        2, 4366.4f, 222.9f, 4277.9f, 222.9f, 1, 3995f, 222.9f, 1, 4120.7f, 92.9f, 4
    };

    private static final float[][] DATA = {G_M, G_A, G_S, G_I, G_R};

    /** Builds the path of letter {@code i} scaled by {@code s} (design units to pixels). */
    static Path path(int i, float s) {
        float[] d = DATA[i];
        Path p = new Path();
        int k = 0;
        while (k < d.length) {
            int op = (int) d[k++];
            switch (op) {
                case 0: p.moveTo(d[k] * s, d[k + 1] * s); k += 2; break;
                case 1: p.lineTo(d[k] * s, d[k + 1] * s); k += 2; break;
                case 2: p.quadTo(d[k] * s, d[k + 1] * s, d[k + 2] * s, d[k + 3] * s); k += 4; break;
                case 3: p.cubicTo(d[k] * s, d[k + 1] * s, d[k + 2] * s, d[k + 3] * s, d[k + 4] * s, d[k + 5] * s); k += 6; break;
                default: p.close(); break;
            }
        }
        p.setFillType(Path.FillType.WINDING);
        return p;
    }
}
