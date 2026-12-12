/*
 * This program is free software: you can redistribute it and/or modify
 *   it under the terms of the GNU General Public License as published by
 *   the Free Software Foundation, either version 3 of the License, or
 *   (at your option) any later version.
 *
 *   This program is distributed in the hope that it will be useful,
 *   but WITHOUT ANY WARRANTY; without even the implied warranty of
 *   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *   GNU General Public License for more details.
 *
 *   You should have received a copy of the GNU General Public License
 *   along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package fr.neatmonster.nocheatplus.utilities.collision;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ShapeUtils {
    // Fixed-point quantization
    public static final int FP_SCALE = 1 << 12; // 4096 (safe for 0.1875, 1/16, etc)
    private static final double EPS = 1.0E-9;

    private static int fp(double v) {
        return (int) Math.round(v * FP_SCALE);
    }
    
    private static long keyYZ(int minY, int maxY, int minZ, int maxZ) {
        return (((long)minY) << 48)
             | (((long)maxY) << 32)
             | (((long)minZ) << 16)
             | ((long)maxZ);
    }

    private static long keyXZ(int minX, int maxX, int minZ, int maxZ) {
        return (((long)minX) << 48)
             | (((long)maxX) << 32)
             | (((long)minZ) << 16)
             | ((long)maxZ);
    }

    private static long keyXY(int minX, int maxX, int minY, int maxY) {
        return (((long)minX) << 48)
             | (((long)maxX) << 32)
             | (((long)minY) << 16)
             | ((long)maxY);
    }
    
    private static double[] mergeAxis(double[] in, int axis) {
        // axis: 0 = X, 1 = Y, 2 = Z

        Map<Long, ArrayList<Integer>> groups = new HashMap<>();

        int boxCount = in.length / 6;

        // --- group boxes ---
        for (int i = 0; i < boxCount; i++) {
            int o = i * 6;

            int minX = fp(in[o]);
            int minY = fp(in[o + 1]);
            int minZ = fp(in[o + 2]);
            int maxX = fp(in[o + 3]);
            int maxY = fp(in[o + 4]);
            int maxZ = fp(in[o + 5]);

            long key;
            if (axis == 0) key = keyYZ(minY, maxY, minZ, maxZ);
            else if (axis == 1) key = keyXZ(minX, maxX, minZ, maxZ);
            else key = keyXY(minX, maxX, minY, maxY);

            groups.computeIfAbsent(key, k -> new ArrayList<Integer>()).add(i);
        }

        ArrayList<Double> out = new ArrayList<Double>();

        // --- merge inside each group ---
        for (ArrayList<Integer> list : groups.values()) {
            list.sort((a, b) -> {
                int oa = a * 6;
                int ob = b * 6;
                return Double.compare(in[oa + axis], in[ob + axis]);
            });

            int first = list.get(0);
            int fo = first * 6;

            double minX = in[fo];
            double minY = in[fo + 1];
            double minZ = in[fo + 2];
            double maxX = in[fo + 3];
            double maxY = in[fo + 4];
            double maxZ = in[fo + 5];

            for (int i = 1; i < list.size(); i++) {
                int idx = list.get(i);
                int o = idx * 6;

                boolean touch;
                if (axis == 0) touch = in[o] <= maxX + EPS;
                else if (axis == 1) touch = in[o + 1] <= maxY + EPS;
                else touch = in[o + 2] <= maxZ + EPS;

                if (touch) {
                    // Extend across a shared face or an overlap. Identical cross-sections union on this axis.
                    if (axis == 0) maxX = Math.max(maxX, in[o + 3]);
                    else if (axis == 1) maxY = Math.max(maxY, in[o + 4]);
                    else maxZ = Math.max(maxZ, in[o + 5]);
                } else {
                    // flush
                    out.add(minX); out.add(minY); out.add(minZ);
                    out.add(maxX); out.add(maxY); out.add(maxZ);

                    minX = in[o];
                    minY = in[o + 1];
                    minZ = in[o + 2];
                    maxX = in[o + 3];
                    maxY = in[o + 4];
                    maxZ = in[o + 5];
                }
            }

            out.add(minX); out.add(minY); out.add(minZ);
            out.add(maxX); out.add(maxY); out.add(maxZ);
        }
        double[] fres = new double[out.size()];
        for (int i= 0; i < out.size(); i++) {
            fres[i] = out.get(i);
        }
        return fres;
    }
    
    public static double[] merge(double[] a, double[] b) {
        return optimize(add(a,b));
    }

    /**
     * Merges every box of {@code a} and {@code b} on the plane perpendicular to {@code eliminatedAxis}.
     * @param eliminatedAxis 0 = X, 1 = Y, 2 = Z. That axis is not a reason to keep boxes apart,
     *        but boxes that neither touch nor overlap on it are not combined.
     */
    public static double[] merge(final double[] a, final double[] b, final int eliminatedAxis) {
        if (a == null || a.length == 0) return merge(b, eliminatedAxis);
        if (b == null || b.length == 0) return merge(a, eliminatedAxis);
        return merge(add(a, b), eliminatedAxis);
    }

    /**
     * Merges {@code shape} into a 2D shape by eliminating one axis.
     * Boxes are combined along the other two axes only when their intervals on
     * {@code eliminatedAxis} touch or overlap; otherwise they stay separate.
     * A box that already covers the unit square on that plane is never shrunk.
     *
     * @param eliminatedAxis 0 = X, 1 = Y, 2 = Z
     * @return the merged boxes, still stored as 6 values each. The eliminated axis
     *         holds the overlap where a combined rectangle is valid.
     */
    public static double[] merge(final double[] shape, final int eliminatedAxis) {
        if (shape == null || shape.length <= 6 || eliminatedAxis < 0 || eliminatedAxis > 2) {
            return shape;
        }
        final int axisA = (eliminatedAxis + 1) % 3;
        final int axisB = (eliminatedAxis + 2) % 3;
        double[] prev;
        double[] cur = shape;
        do {
            prev = cur;
            cur = mergePlane(cur, axisA, eliminatedAxis);
            cur = mergePlane(cur, axisB, eliminatedAxis);
        } while (cur.length < prev.length);
        return cur;
    }

    /**
     * @return true when some box covers {@code [0, 1]} on both axes that are not {@code eliminatedAxis}.
     */
    public static boolean isFull2D(final double[] shape, final int eliminatedAxis) {
        if (shape == null || eliminatedAxis < 0 || eliminatedAxis > 2) return false;
        final int a = (eliminatedAxis + 1) % 3;
        final int b = (eliminatedAxis + 2) % 3;
        for (int i = 0; i + 5 < shape.length; i += 6) {
            if (coversUnit(shape, i, a) && coversUnit(shape, i, b)) return true;
        }
        return false;
    }

    /**
     * True when the face the two blocks share has no opening: the boxes of {@code last} that
     * touch its exit side, together with the boxes of {@code next} that touch its entry side,
     * cover the whole plane. Catches an L followed by the inverted L, and a full entry face.
     *
     * @param direction step sign along {@code eliminatedAxis}, from {@code last} to {@code next}
     */
    public static boolean sealsBoundary(final double[] last, final double[] next, final int eliminatedAxis, final int direction) {
        if (direction == 0 || eliminatedAxis < 0 || eliminatedAxis > 2) return false;
        final ArrayList<Double> out = new ArrayList<Double>();
        addFaceBoxes(out, last, eliminatedAxis, direction > 0);
        addFaceBoxes(out, next, eliminatedAxis, direction < 0);
        if (out.isEmpty()) return false;
        final double[] flat = new double[out.size()];
        for (int i = 0; i < flat.length; i++) flat[i] = out.get(i);
        return isFull2D(merge(flat, eliminatedAxis), eliminatedAxis);
    }

    /** Boxes touching the max side (or min side) of {@code axis}, stretched to [0, 1] on it so they all connect. */
    private static void addFaceBoxes(final ArrayList<Double> out, final double[] shape, final int axis, final boolean maxSide) {
        if (shape == null) return;
        for (int i = 0; i + 5 < shape.length; i += 6) {
            final boolean touches = maxSide ? shape[i + 3 + axis] >= 1.0 - EPS : shape[i + axis] <= EPS;
            if (!touches) continue;
            for (int k = 0; k < 6; k++) {
                out.add(k == axis ? 0.0 : k == axis + 3 ? 1.0 : shape[i + k]);
            }
        }
    }

    /**
     * True when a full 2D face sits on the entry side of {@code eliminatedAxis}.
     * A positive step enters at 0; a negative step enters at 1.
     */
    public static boolean coversEntry(final double[] shape, final int eliminatedAxis, final int direction) {
        if (shape == null || direction == 0 || eliminatedAxis < 0 || eliminatedAxis > 2) return false;
        final int a = (eliminatedAxis + 1) % 3;
        final int b = (eliminatedAxis + 2) % 3;
        for (int i = 0; i + 5 < shape.length; i += 6) {
            if (!coversUnit(shape, i, a) || !coversUnit(shape, i, b)) continue;
            if (direction > 0) {
                if (shape[i + eliminatedAxis] <= EPS) return true;
            } else if (shape[i + 3 + eliminatedAxis] >= 1.0 - EPS) {
                return true;
            }
        }
        return false;
    }

    /**
     * Moves a shape by a block step. The input array is not modified.
     */
    public static double[] shift(final double[] shape, final double dx, final double dy, final double dz) {
        if (shape == null || (dx == 0.0 && dy == 0.0 && dz == 0.0)) return shape;
        final double[] out = shape.clone();
        for (int i = 0; i + 5 < out.length; i += 6) {
            out[i] += dx;
            out[i + 1] += dy;
            out[i + 2] += dz;
            out[i + 3] += dx;
            out[i + 4] += dy;
            out[i + 5] += dz;
        }
        return out;
    }

    private static boolean coversUnit(final double[] shape, final int offset, final int axis) {
        return shape[offset + axis] <= EPS && shape[offset + 3 + axis] >= 1.0 - EPS;
    }

    private static boolean coversUnitBox(final double[] box, final int axis) {
        return box[axis] <= EPS && box[axis + 3] >= 1.0 - EPS;
    }

    private static long pack2(final int min, final int max) {
        return (((long) min) << 32) | (max & 0xFFFFFFFFL);
    }

    private static void copyBox(final double[] in, final int index, final double[] dst) {
        System.arraycopy(in, index * 6, dst, 0, 6);
    }

    private static void addBox(final ArrayList<Double> out, final double[] box) {
        for (int i = 0; i < 6; i++) out.add(box[i]);
    }

    private static boolean connected(final double minA, final double maxA, final double minB, final double maxB) {
        return minB <= maxA + EPS && maxB >= minA - EPS;
    }

    /**
     * Merge boxes along {@code axis}, grouping only by the axis that is neither
     * {@code axis} nor {@code eliminatedAxis}.
     */
    private static double[] mergePlane(final double[] in, final int axis, final int eliminatedAxis) {
        final int keyAxis = 3 - axis - eliminatedAxis;
        final Map<Long, ArrayList<Integer>> groups = new HashMap<Long, ArrayList<Integer>>();
        final int boxCount = in.length / 6;
        for (int i = 0; i < boxCount; i++) {
            final int o = i * 6;
            final long key = pack2(fp(in[o + keyAxis]), fp(in[o + 3 + keyAxis]));
            groups.computeIfAbsent(key, k -> new ArrayList<Integer>()).add(i);
        }

        final ArrayList<Double> out = new ArrayList<Double>();
        final double[] cur = new double[6];
        final double[] nxt = new double[6];
        for (final ArrayList<Integer> list : groups.values()) {
            list.sort((a, b) -> {
                final int cmp = Double.compare(in[a * 6 + axis], in[b * 6 + axis]);
                if (cmp != 0) return cmp;
                // Wider box first, so a shorter neighbour cannot shrink it.
                return Double.compare(in[b * 6 + 3 + axis], in[a * 6 + 3 + axis]);
            });

            copyBox(in, list.get(0), cur);
            for (int i = 1; i < list.size(); i++) {
                copyBox(in, list.get(i), nxt);
                final double minM = cur[axis];
                final double maxM = cur[axis + 3];
                final double nMinM = nxt[axis];
                final double nMaxM = nxt[axis + 3];
                final double minE = cur[eliminatedAxis];
                final double maxE = cur[eliminatedAxis + 3];
                final double nMinE = nxt[eliminatedAxis];
                final double nMaxE = nxt[eliminatedAxis + 3];

                if (!connected(minM, maxM, nMinM, nMaxM) || !connected(minE, maxE, nMinE, nMaxE)) {
                    // Gap on the merge axis, or not touching on the eliminated axis: do not combine.
                    addBox(out, cur);
                    System.arraycopy(nxt, 0, cur, 0, 6);
                    continue;
                }

                final boolean contained = nMinM >= minM - EPS && nMaxM <= maxM + EPS;
                final boolean currentFull = coversUnitBox(cur, axis) && coversUnitBox(cur, keyAxis);
                final boolean nextFull = coversUnitBox(nxt, axis) && coversUnitBox(nxt, keyAxis);
                if (contained || currentFull) {
                    addBox(out, nxt);
                    continue;
                }
                if (nextFull) {
                    addBox(out, cur);
                    System.arraycopy(nxt, 0, cur, 0, 6);
                    continue;
                }

                final double iMinE = Math.max(minE, nMinE);
                final double iMaxE = Math.min(maxE, nMaxE);
                cur[axis + 3] = Math.max(maxM, nMaxM);
                // A shared face has no thickness; keep the contact instead of an inverted interval.
                if (iMinE > iMaxE) {
                    final double contact = (iMinE + iMaxE) * 0.5;
                    cur[eliminatedAxis] = contact;
                    cur[eliminatedAxis + 3] = contact;
                } else {
                    cur[eliminatedAxis] = iMinE;
                    cur[eliminatedAxis + 3] = iMaxE;
                }
            }
            addBox(out, cur);
        }

        final double[] fres = new double[out.size()];
        for (int i = 0; i < out.size(); i++) fres[i] = out.get(i);
        return fres;
    }

    public static double[] optimize(double[] shape) {
        if (shape.length <= 6) {
            return shape; // already minimal
        }

        double[] prev;
        double[] cur = shape;

        do {
            prev = cur;
            cur = mergeAxis(cur, 0); // X
            cur = mergeAxis(cur, 1); // Y
            cur = mergeAxis(cur, 2); // Z
        } while (cur.length < prev.length);

        return cur;
    }

    public static List<Axis> getRelative(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                                   double tminX, double tminY, double tminZ, double tmaxX, double tmaxY, double tmaxZ) {
        final List<Axis> list = new ArrayList<Axis>();
        if (minX == tmaxX || maxX == tminX) {
            list.add(Axis.X_AXIS);
        }
        if (minY == tmaxY || maxY == tminY) {
            list.add(Axis.Y_AXIS);
        }
        if (minZ == tmaxZ || maxZ == tminZ) {
            list.add(Axis.Z_AXIS);
        }
        return list;
    }

    public static boolean sameshape(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, double tminX,
                              double tminY, double tminZ, double tmaxX, double tmaxY, double tmaxZ) {
        final double dx = maxX - minX;
        final double dy = maxY - minY;
        final double dz = maxZ - minZ;
        final double tdx = tmaxX - tminX;
        final double tdy = tmaxY - tminY;
        final double tdz = tmaxZ - tminZ;
        return dx == tdx && dy == tdy && dz == tdz;
    }
    
    /**
     * Concatenates two {@code double[]} arrays into a single array.
     * <p>
     * The contents of {@code array1} are placed first, followed by the contents
     * of {@code array2}. The resulting array has a length equal to the sum of
     * the lengths of the two input arrays.
     * </p>
     *
     * <pre>
     * Example:
     * array1 = {1.0, 2.0}
     * array2 = {3.0, 4.0}
     * result = {1.0, 2.0, 3.0, 4.0}
     * </pre>
     *
     * @param array1 the first array, may be empty but not {@code null}
     * @param array2 the second array, may be empty but not {@code null}
     * @return a new array containing all elements of {@code array1} followed by
     *         all elements of {@code array2}
     */
    public static double[] add(final double[] array1, final double[] array2) {
        final double[] newArray = new double[array1.length + array2.length];
        System.arraycopy(array1, 0, newArray, 0, array1.length);
        System.arraycopy(array2, 0, newArray, array1.length, array2.length);
        return newArray;
    }
}
