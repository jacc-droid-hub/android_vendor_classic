package com.android.noisefield;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Fits the hand-plotted background mesh (screen units, top and bottom edges at y = 1 and
 * y = -1) to screens taller than 16:9: the mesh keeps its 16:9 proportions in the middle,
 * and its top and bottom edge colours carry on to the screen's edges, instead of the
 * whole gradient stretching (which looks zoomed in).
 */
final class TallScreenMesh {
    private static final float DESIGN_ASPECT = 16f / 9f;

    private TallScreenMesh() {
    }

    /** The csv lines (x,y,r,g,b; three per triangle) for a w x h screen. */
    static List<String> fit(List<String> lines, int w, int h) {
        if (w <= 0 || h <= 0 || (float) h / w <= DESIGN_ASPECT * 1.01f) {
            return lines;
        }
        float s = DESIGN_ASPECT / ((float) h / w);
        TreeMap<Float, String> top = new TreeMap<Float, String>();
        TreeMap<Float, String> bottom = new TreeMap<Float, String>();
        ArrayList<String> out = new ArrayList<String>();
        for (String line : lines) {
            String[] v = line.trim().split(",");
            if (v.length < 5) {
                continue;
            }
            float x = Float.parseFloat(v[0]);
            float y = Float.parseFloat(v[1]);
            String rgb = v[2] + "," + v[3] + "," + v[4];
            if (y >= 1f && !top.containsKey(x)) {
                top.put(x, rgb);
            } else if (y <= -1f && !bottom.containsKey(x)) {
                bottom.put(x, rgb);
            }
            out.add(x + "," + (y * s) + "," + rgb);
        }
        strip(out, top, s, 1.01f);
        strip(out, bottom, -s, -1.01f);
        return out;
    }

    /** Two triangles per edge segment, from the mesh's edge (y = from) to the screen's. */
    private static void strip(List<String> out, TreeMap<Float, String> edge, float from,
            float to) {
        Map.Entry<Float, String> prev = null;
        for (Map.Entry<Float, String> e : edge.entrySet()) {
            if (prev != null) {
                String a0 = prev.getKey() + "," + from + "," + prev.getValue();
                String a1 = prev.getKey() + "," + to + "," + prev.getValue();
                String b0 = e.getKey() + "," + from + "," + e.getValue();
                String b1 = e.getKey() + "," + to + "," + e.getValue();
                // Same facing as the mesh (back faces aren't drawn): the order flips below it
                if (to > from) {
                    out.add(a0); out.add(b0); out.add(a1);
                    out.add(b0); out.add(b1); out.add(a1);
                } else {
                    out.add(a0); out.add(a1); out.add(b0);
                    out.add(b0); out.add(a1); out.add(b1);
                }
            }
            prev = e;
        }
    }
}
