package io.brodgar.world;

import haven.*;
import java.util.*;
import java.util.function.*;

/**
 * An object that is itself ground to stand on, such as a dock: it says so, along with where its floors are.
 *
 * <p>The mark travels behind the height in {@code OD_ZOFF}, where a client that does not know it reads the
 * height and leaves the rest. A server that sends no such thing has no floors, and everything here is then a
 * pass-through. After the {@code int16} height: a {@code uint8} count of floors, and of each a {@code uint8}
 * count of corners and the corners, three {@code int16} each, in hundredths of a map unit: x and y as seen
 * from the object, and the height above the map surface where the object is. A floor is a flat, convex polygon.
 */
public class Floor extends GAttrib {
    /** How far the planks reach past the floor, which ends where the feet of somebody on it still are on them. */
    private static final double EDGE = 2.0;
    private final Part[] parts;

    private Floor(Gob gob, Part[] parts) {
        super(gob);
        this.parts = parts;
    }

    /** Takes what is left of an {@code OD_ZOFF} message. */
    public static void parse(Gob gob, Message msg) {
        Part[] parts = parts(msg);
        if(parts.length > 0)
            gob.setattr(new Floor(gob, parts));
        else
            gob.delattr(Floor.class);
    }

    static Part[] parts(Message msg) {
        if(msg.eom())
            return new Part[0];
        Part[] ret = new Part[msg.uint8()];
        for(int i = 0; i < ret.length; i++) {
            double[][] c = new double[msg.uint8()][3];
            for(double[] p : c) {
                for(int o = 0; o < 3; o++)
                    p[o] = msg.int16() / 100.0;
            }
            ret[i] = new Part(c);
        }
        return ret;
    }

    /** One flat, convex piece: its corners, and the plane {@code z = x * px + y * py + pz} through them. */
    static class Part {
        final double[][] c;
        final double px, py, pz, turn;

        Part(double[][] c) {
            if(c.length < 3)
                throw new Message.FormatError("a floor of " + c.length + " corners");
            this.c = c;
            double ax = c[1][0] - c[0][0], ay = c[1][1] - c[0][1], az = c[1][2] - c[0][2];
            double bx = c[2][0] - c[0][0], by = c[2][1] - c[0][1], bz = c[2][2] - c[0][2];
            double det = (ax * by) - (ay * bx);
            if(det == 0)
                throw new Message.FormatError("a floor with its first corners in line");
            this.px = ((az * by) - (ay * bz)) / det;
            this.py = ((ax * bz) - (az * bx)) / det;
            this.pz = c[0][2] - (c[0][0] * px) - (c[0][1] * py);
            this.turn = Math.signum(det);
        }

        double z(double x, double y) {
            return (x * px) + (y * py) + pz;
        }

        boolean covers(double x, double y) {
            for(int i = 0; i < c.length; i++) {
                double[] p = c[i], q = c[(i + 1) % c.length];
                double dx = q[0] - p[0], dy = q[1] - p[1];
                double in = turn * ((dx * (y - p[1])) - (dy * (x - p[0])));
                if(in < -EDGE * Math.hypot(dx, dy))
                    return false;
            }
            return true;
        }

        /** How far along the way from {@code a} to {@code b} one comes down on it, or NaN. */
        double meet(double[] a, double[] b) {
            double fa = a[2] - z(a[0], a[1]), fb = b[2] - z(b[0], b[1]);
            if(!((fa > 0) && (fb <= 0)))
                return Double.NaN;
            double t = fa / (fa - fb);
            return covers(a[0] + ((b[0] - a[0]) * t), a[1] + ((b[1] - a[1]) * t)) ? t : Double.NaN;
        }
    }

    /** Where the object is now, for turning places on the map into places as seen from it. */
    private class Frame {
        final Coord2d at;
        final double sin, cos, z;

        Frame() {
            this.at = Coord2d.of(gob.getc());
            this.sin = Math.sin(gob.a);
            this.cos = Math.cos(gob.a);
            this.z = gob.glob.map.getcz(at);
        }

        double[] local(double x, double y, double z) {
            double dx = x - at.x, dy = y - at.y;
            return new double[] {(dx * cos) + (dy * sin), (dy * cos) - (dx * sin), z - this.z};
        }
    }

    private static List<Floor> all(Glob glob) {
        List<Floor> ret = null;
        synchronized(glob.oc) {
            for(Gob gob : glob.oc) {
                Floor f = gob.getattr(Floor.class);
                if((f == null) || (gob.getattr(Following.class) != null))   // carried, it is nobody's ground
                    continue;
                if(ret == null)
                    ret = new ArrayList<>();
                ret.add(f);
            }
        }
        return (ret == null) ? Collections.emptyList() : ret;
    }

    /**
     * What a pick of the terrain is to answer to, so that a floor under the pointer counts as the ground
     * there: {@code cb} itself where there are no floors, or none under the pointer.
     *
     * @param ray the two ends of the pointer's ray in the scene, or null; asked only where there are floors
     */
    public static Consumer<Coord2d> pick(Glob glob, Supplier<Coord3f[]> ray, Consumer<Coord2d> cb) {
        List<Floor> floors = all(glob);
        Coord3f[] r = floors.isEmpty() ? null : ray.get();
        if(r == null)
            return cb;
        // The scene's y runs the other way from the map's.
        double ax = r[0].x, ay = -r[0].y, az = r[0].z, bx = r[1].x, by = -r[1].y, bz = r[1].z;
        double best = Double.NaN;
        for(Floor f : floors) {
            try {
                Frame fr = f.new Frame();
                double[] a = fr.local(ax, ay, az), b = fr.local(bx, by, bz);
                for(Part p : f.parts) {
                    double t = p.meet(a, b);
                    if(!Double.isNaN(t) && !(t >= best))
                        best = t;
                }
            } catch(Loading l) {
                // No ground under it yet, so it is not to be seen either.
            }
        }
        if(Double.isNaN(best))
            return cb;
        double t = best, dx = bx - ax, dy = by - ay, dz = bz - az;
        Coord2d at = Coord2d.of(ax + (dx * t), ay + (dy * t));
        return mc -> {
            if(mc != null) {
                try {
                    double z = glob.map.getcz(mc);
                    double g = (((mc.x - ax) * dx) + ((mc.y - ay) * dy) + ((z - az) * dz)) / ((dx * dx) + (dy * dy) + (dz * dz));
                    if(g < t) {   // the terrain is in front of it
                        cb.accept(mc);
                        return;
                    }
                } catch(Loading l) {
                }
            }
            cb.accept(at);
        };
    }

    /** Has something that is about to be put down drawn on the highest floor over its place, if any. */
    public static void stand(Gob gob) {
        double top = Double.NaN;
        for(Floor f : all(gob.glob)) {
            try {
                Frame fr = f.new Frame();
                double[] p = fr.local(gob.rc.x, gob.rc.y, 0);
                for(Part part : f.parts) {
                    double z = fr.z + part.z(p[0], p[1]);
                    if(part.covers(p[0], p[1]) && !(z <= top))
                        top = z;
                }
            } catch(Loading l) {
            }
        }
        try {
            if(!Double.isNaN(top)) {
                gob.setattr(new DrawOffset(gob, Coord3f.of(0, 0, (float)(top - gob.glob.map.getcz(gob.rc)))));
                return;
            }
        } catch(Loading l) {
        }
        gob.delattr(DrawOffset.class);
    }
}
