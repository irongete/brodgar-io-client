/*
 *  This file is part of the Haven & Hearth game client.
 *  Copyright (C) 2009 Fredrik Tolf <fredrik@dolda2000.com>, and
 *                     Björn Johannessen <johannessen.bjorn@gmail.com>
 *
 *  Redistribution and/or modification of this file is subject to the
 *  terms of the GNU Lesser General Public License, version 3, as
 *  published by the Free Software Foundation.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  Other parts of this source tree adhere to other copying
 *  rights. Please see the file `COPYING' in the root directory of the
 *  source tree for details.
 *
 *  A copy the GNU Lesser General Public License is distributed along
 *  with the source tree of which this file is a part in the file
 *  `doc/LPGL-3'. If it is missing for any reason, please see the Free
 *  Software Foundation's website at <http://www.fsf.org/>, or write
 *  to the Free Software Foundation, Inc., 59 Temple Place, Suite 330,
 *  Boston, MA 02111-1307 USA
 */

package haven;

import static haven.MCache.cmaps;
import static haven.MCache.tilesz;
import static haven.OCache.posres;
import java.awt.Color;
import java.awt.event.KeyEvent;
import java.util.*;
import java.util.function.*;
import java.lang.ref.*;
import java.lang.reflect.*;
import haven.render.*;
import haven.MCache.OverlayInfo;
import haven.render.sl.Uniform;
import haven.render.sl.Type;

public class MapView extends PView implements DTarget, Console.Directory {
    public static boolean clickdb = false;
    public long plgob = -1;
    public Coord2d cc;
    private final Glob glob;
    private int view = 2;

    private Collection<Delayed> delayed = new LinkedList<Delayed>();
    private Collection<Delayed> delayed2 = new LinkedList<Delayed>();
    public Camera camera = restorecam();
    /* addon: (audit2 B06) volatile -- addonPlacing() reads it from whatever thread an addon's Lua is on,
     * and the UI thread replaces it when the server puts a ghost on the cursor or takes it off. */
    private volatile Loader.Future<Plob> placing = null;
    private Grabber grab;
    private Selector selection;
    private Coord3f camoff = new Coord3f(Coord3f.o);
    public double shake = 0.0;
    public static double plobpgran = Utils.getprefd("plobpgran", 8);
    public static double plobagran = Utils.getprefd("plobagran", 12);
    public static boolean invcamx = Utils.getprefb("invcamx", false);
    public static boolean invcamy = Utils.getprefb("invcamy", false);
    /* cam: the default camera's options (Options -> Camera). DefaultCam reads them every time it needs one,
     * so a box ticked in the panel takes effect on the camera in use at once. */
    public static boolean dcamzoom = Utils.getprefb("dcamzoom", true);   // proportional zoom
    public static int dcamzsmooth = Utils.getprefi("dcamzsmooth", 15);   // zoom ease, hundredths of a second
    public static int dcamfov = Utils.getprefi("dcamfov", 31);           // vertical field of view, degrees
    public static boolean dcamgnd = Utils.getprefb("dcamgnd", true);     // collide with the ground
    public static boolean dcamobj = Utils.getprefb("dcamobj", false);     // collide with objects
    public static boolean dcamfp = Utils.getprefb("dcamfp", true);       // first person past the closest zoom
    public static boolean dcamup = Utils.getprefb("dcamup", true);       // tilt below the horizon
    /* addon: (120.1) the view distance's settings -- the remembered ground, drawn past the streamed
     * ring out of the client's own record. They are the CLIENT's and not one view's: every session up
     * draws its own recalled ground out of its own record, and a switch the user flips once must move all
     * of them -- so these are statics with like-named prefs, written in one statement the way invcamx
     * above is, and there is no second place a value could be left behind in.
     *
     * recallrange is the drawn reach in grids around where the camera looks; Recall reads one grid further
     * for the fill margin. The bounds are stated here, once, because the panel's slider, the Lua option's
     * refusal and this field's own clamp are three readers of one fact. The Performance page's slider
     * starts at recallrangepanel; a 1 written from Lua stands and shows at its lowest end. recallrangedef is
     * what a client with no stored range starts at.
     *
     * How much of that is drawn at full detail, as real cut meshes, is the far ground's to say
     * (io.brodgar.session.RecallLod): the grids close enough to the camera's eye that anything coarser
     * would show, and past them the map database's zoom grids, each at the detail its size on screen calls
     * for.
     *
     * loddist is how far each step of that chain stands from the camera -- the grids drawn whole, then each
     * coarser zoom level -- as a percentage of where the far ground puts it: at 50 every step stands at half
     * the distance, at 200 at twice it. The ring held whole around the character stays whole whatever it
     * says. The Performance page's slider and this field's own clamp read its bounds; it has no Lua option. */
    public static final int recallrangemin = 1, recallrangemax = 512, recallrangepanel = 2, recallrangedef = 8;
    public static final int loddistmin = 25, loddistmax = 200, loddistdef = 100;
    public static boolean recallon = Utils.getprefb("recallon", true);
    public static int recallrange = Utils.clip(Utils.getprefi("recallrange", recallrangedef), recallrangemin, recallrangemax);
    public static int loddist = Utils.clip(Utils.getprefi("loddist", loddistdef), loddistmin, loddistmax);
    /* How far from its centre the recalled ground can stand, in world units: the range and the grid the
     * centre is in, corner-on. What a camera's far plane has to reach for the view distance to be seen. */
    public static float recallreach() {
	return((float)((recallrange + 1) * MCache.cmaps.x * MCache.tilesz.x * Math.sqrt(2)));
    }
    /* addon: brightness -- how far amblight() mixes the sun's colours towards a fixed sunny noon: 1 is the
     * sun as the game (or the improved sky) lights it, 2 is that noon outright, night or day, the light other
     * clients call night vision. In between is the mix. The Video page's slider and video():brightness(). */
    public static final double brightmin = 1.0, brightmax = 2.0;
    static final Color brightamb = new Color(96, 96, 160), brightdif = new Color(255, 255, 208), brightspc = new Color(255, 255, 255);
    public static volatile double brightness = Utils.clip(Utils.getprefd("brightness", brightmin), brightmin, brightmax);
    public static void brightness(double b) {
	Utils.setprefd("brightness", brightness = Utils.clip(b, brightmin, brightmax));
	io.brodgar.ambience.Ambience.lightgen++;   // addon: the cel dimming reads it (Ambience.celscale)
    }
    private static Color brighten(Color c, Color to, double t) {
	if(t <= 0)
	    return(c);
	return(new Color((int)Math.round(c.getRed()   + (to.getRed()   - c.getRed())   * t),
			 (int)Math.round(c.getGreen() + (to.getGreen() - c.getGreen()) * t),
			 (int)Math.round(c.getBlue()  + (to.getBlue()  - c.getBlue())  * t),
			 c.getAlpha()));
    }
    /* addon: (066.2) linked, so camnames() -- and the Options ▸ Camera dropdown reading it -- comes
     * out in the order the camera classes are declared, rather than in a hash order nobody chose. */
    private static final Map<String, Class<? extends Camera>> camtypes = new LinkedHashMap<String, Class<? extends Camera>>();
    
    public interface Delayed {
	public void run(GOut g);
    }

    public interface Grabber {
	boolean mmousedown(Coord mc, int button);
	boolean mmouseup(Coord mc, int button);
	boolean mmousewheel(Coord mc, int amount);
	void mmousemove(Coord mc);
    }

    public abstract class Camera implements Pipe.Op {
	protected haven.render.Camera view = new haven.render.Camera(Matrix4f.identity());
	protected Projection proj = new Projection(Matrix4f.identity());
	
	public Camera() {
	    resized();
	}

	public boolean keydown(KeyDownEvent ev) {
	    return(false);
	}

	public boolean click(Coord sc) {
	    return(false);
	}
	public void drag(Coord sc) {}
	public void release() {}
	public boolean wheel(MouseWheelEvent ev) {
	    return(false);
	}

	/* Camera-axis inversion (Options -> Camera). Applied to the raw pixel
	 * delta before it drives rotation/elevation, so every camera type shares
	 * the same two toggles. */
	protected float invdx(int dx) {return(invcamx ? -dx : dx);}
	protected float invdy(int dy) {return(invcamy ? -dy : dy);}

	public void resized() {
	    float field = 0.5f;
	    float aspect = ((float)sz.y) / ((float)sz.x);
	    proj = Projection.frustum(-field, field, -aspect * field, aspect * field, 1, 2000);
	}

	public void apply(Pipe p) {
	    proj.apply(p);
	    view.apply(p);
	}
	
	public abstract float angle();
	public abstract void tick(double dt);

	/* cam: is the eye inside the player's own model? The view withholds the model while it is (fpsync). */
	public boolean firstperson() {return(false);}

	public String stats() {return("N/A");}

	/* rts: become the camera another session was being played with. A camera is an inner class of
	 * the view it draws, so several sessions cannot share one object -- what is shared is its
	 * STATE, copied here on every switch of screen so that the player has one camera and not one
	 * per character.
	 *
	 * Copied by reflection, over the subclass chain and no further: the angle, the zoom, the
	 * elevation and every option a camera type of its own invents are the player's settings and
	 * are all it has, so listing them by hand would be five lists to keep in step with upstream and
	 * one silently missed field per camera added. The chain stops at Camera itself because `view`
	 * and `proj` are not settings -- they are this view's own render state, derived from a size the
	 * other view need not share, and resized() below rebuilds them.
	 *
	 * A field holding a PLACE is nulled instead of copied, whatever its class invented it for.
	 * Coordinates are per-session: the other login's frame is a different one, and its screen is a
	 * drag that ended when the screen changed hands. Every such field in the shipped cameras is a
	 * cache the next tick refills -- except the RTS camera's pan, which is a setting, and is put
	 * back in this session's own frame by the override there.
	 *
	 * @param off this session's frame minus the other's, or null when the two cannot be related. */
	public void restate(Camera from, Coord2d off) {
	    if((from == null) || (from.getClass() != getClass()))
		return;
	    for(Class<?> c = getClass(); (c != Camera.class) && (c != null); c = c.getSuperclass()) {
		for(Field f : c.getDeclaredFields()) {
		    int mod = f.getModifiers();
		    if(Modifier.isStatic(mod) || Modifier.isFinal(mod) || f.isSynthetic())
			continue;
		    Class<?> t = f.getType();
		    boolean place = (t == Coord.class) || (t == Coord2d.class) || (t == Coord3f.class);
		    try {
			f.setAccessible(true);
			f.set(this, place ? null : f.get(from));
		    } catch(ReflectiveOperationException e) {
			new Warning(e, "camera: could not carry " + f.getName() + " across").issue();
		    }
		}
	    }
	    resized();
	}
    }
    
    public class FollowCam extends Camera {
	private final float fr = 0.0f, h = 10.0f;
	private float ca, cd;
	private Coord3f curc = null;
	private float elev, telev;
	private float angl, tangl;
	private Coord dragorig = null;
	private float anglorig;
	
	public FollowCam() {
	    elev = telev = (float)Math.PI / 6.0f;
	    angl = tangl = 0.0f;
	}
	
	public void resized() {
	    ca = (float)sz.y / (float)sz.x;
	    cd = 400.0f * ca;
	}
	
	public boolean click(Coord c) {
	    anglorig = tangl;
	    dragorig = c;
	    return(true);
	}
	
	public void drag(Coord c) {
	    tangl = anglorig + (invdx(c.x - dragorig.x) / 100.0f);
	    tangl = tangl % ((float)Math.PI * 2.0f);
	}

	private double f0 = 0.2, f1 = 0.5, f2 = 0.9;
	private double fl = Math.sqrt(2);
	private double fa = ((fl * (f1 - f0)) - (f2 - f0)) / (fl - 2);
	private double fb = ((f2 - f0) - (2 * (f1 - f0))) / (fl - 2);
	private float field(float elev) {
	    double a = elev / (Math.PI / 4);
	    return((float)(f0 + (fa * a) + (fb * Math.sqrt(a))));
	}

	private float dist(float elev) {
	    float da = (float)Math.atan(ca * field(elev));
	    return((float)(((cd - (h / Math.tan(elev))) * Math.sin(elev - da) / Math.sin(da)) - (h / Math.sin(elev))));
	}

	public void tick(double dt) {
	    elev += (telev - elev) * (float)(1.0 - Math.pow(500, -dt));
	    if(Math.abs(telev - elev) < 0.0001)
		elev = telev;
	    
	    float dangl = tangl - angl;
	    while(dangl >  Math.PI) dangl -= (float)(2 * Math.PI);
	    while(dangl < -Math.PI) dangl += (float)(2 * Math.PI);
	    angl += dangl * (float)(1.0 - Math.pow(500, -dt));
	    if(Math.abs(tangl - angl) < 0.0001)
		angl = tangl;
	    
	    Coord3f cc = getcc().invy();
	    if(curc == null)
		curc = cc;
	    float dx = cc.x - curc.x, dy = cc.y - curc.y;
	    float dist = (float)Math.sqrt((dx * dx) + (dy * dy));
	    if(dist > 250) {
		curc = cc;
	    } else if(dist > fr) {
		Coord3f oc = curc;
		float pd = (float)Math.cos(elev) * dist(elev);
		Coord3f cambase = new Coord3f(curc.x + ((float)Math.cos(tangl) * pd), curc.y + ((float)Math.sin(tangl) * pd), 0.0f);
		float a = cc.xyangle(curc);
		float nx = cc.x + ((float)Math.cos(a) * fr), ny = cc.y + ((float)Math.sin(a) * fr);
		Coord3f tgtc = new Coord3f(nx, ny, cc.z);
		curc = curc.add(tgtc.sub(curc).mul((float)(1.0 - Math.pow(500, -dt))));
		if(curc.dist(tgtc) < 0.01)
		    curc = tgtc;
		tangl = curc.xyangle(cambase);
	    }
	    
	    float field = field(elev);
	    view = haven.render.Camera.pointed(curc.add(camoff).add(0.0f, 0.0f, h), dist(elev), elev, angl);
	    proj = Projection.frustum(-field, field, -ca * field, ca * field, 1, 2000);
	}

	public float angle() {
	    return(angl);
	}
	
	private static final float maxang = (float)(Math.PI / 2 - 0.1);
	private static final float mindist = 50.0f;
	public boolean wheel(MouseWheelEvent ev) {
	    float fe = telev;
	    telev += ev.s * telev * 0.02f;
	    if(telev > maxang)
		telev = maxang;
	    if(dist(telev) < mindist)
		telev = fe;
	    return(true);
	}

	public String stats() {
	    return(String.format("%f %f %f", elev, dist(elev), field(elev)));
	}
    }
    static {camtypes.put("follow", FollowCam.class);}

    public class SimpleCam extends Camera {
	private float dist = 50.0f;
	private float elev = (float)Math.PI / 4.0f;
	private float angl = 0.0f;
	private Coord dragorig = null;
	private float elevorig, anglorig;

	public void tick(double dt) {
	    Coord3f cc = getcc().invy();
	    view = haven.render.Camera.pointed(cc.add(camoff).add(0.0f, 0.0f, 15f), dist, elev, angl);
	}
	
	public float angle() {
	    return(angl);
	}
	
	public boolean click(Coord c) {
	    elevorig = elev;
	    anglorig = angl;
	    dragorig = c;
	    return(true);
	}
	
	public void drag(Coord c) {
	    elev = elevorig - (invdy(c.y - dragorig.y) / 100.0f);
	    if(elev < 0.0f) elev = 0.0f;
	    if(elev > (Math.PI / 2.0)) elev = (float)Math.PI / 2.0f;
	    angl = anglorig + (invdx(c.x - dragorig.x) / 100.0f);
	    angl = angl % ((float)Math.PI * 2.0f);
	}

	public boolean wheel(MouseWheelEvent ev) {
	    float d = dist + (float)(ev.s * 25);
	    if(d < 5)
		d = 5;
	    dist = d;
	    return(true);
	}
    }
    static {camtypes.put("worse", SimpleCam.class);}

    public class FreeCam extends Camera {
	/* cam: (F4) where the camera looks -- see OrthoCam.camcc(). */
	protected Coord3f camcc() {
	    return(getcc().invy());
	}

	/* cam: (F4) protected, not private -- RTSCam drives the same controls from the keyboard and
	 * sizes its frustum from the distance. */
	protected float dist = 50.0f, tdist = dist;
	protected float elev = (float)Math.PI / 4.0f, telev = elev;
	protected float angl = 0.0f, tangl = angl;
	private Coord dragorig = null;
	private float elevorig, anglorig;
	private final float pi2 = (float)(Math.PI * 2);
	private Coord3f cc = null;

	public void tick(double dt) {
	    float cf = (1f - (float)Math.pow(500, -dt * 3));
	    angl = angl + ((tangl - angl) * cf);
	    while(angl > pi2) {angl -= pi2; tangl -= pi2; anglorig -= pi2;}
	    while(angl < 0)   {angl += pi2; tangl += pi2; anglorig += pi2;}
	    if(Math.abs(tangl - angl) < 0.0001) angl = tangl;

	    elev = elev + ((telev - elev) * cf);
	    if(Math.abs(telev - elev) < 0.0001) elev = telev;

	    dist = dist + ((tdist - dist) * cf);
	    if(Math.abs(tdist - dist) < 0.0001) dist = tdist;

	    Coord3f mc = camcc();   // cam: (F4) -- was getcc().invy()
	    if((cc == null) || (Math.hypot(mc.x - cc.x, mc.y - cc.y) > 250))
		cc = mc;
	    else
		cc = cc.add(mc.sub(cc).mul(cf));
	    view = haven.render.Camera.pointed(cc.add(0.0f, 0.0f, 15f), dist, elev, angl);
	}

	public float angle() {
	    return(angl);
	}

	public boolean click(Coord c) {
	    elevorig = elev;
	    anglorig = angl;
	    dragorig = c;
	    return(true);
	}

	public void drag(Coord c) {
	    telev = elevorig - (invdy(c.y - dragorig.y) / 100.0f);
	    if(telev < 0.0f) telev = 0.0f;
	    if(telev > (Math.PI / 2.0)) telev = (float)Math.PI / 2.0f;
	    tangl = anglorig + (invdx(c.x - dragorig.x) / 100.0f);
	}

	public boolean wheel(MouseWheelEvent ev) {
	    float d = tdist + (float)(ev.s * 25);
	    if(d < 5)
		d = 5;
	    tdist = d;
	    return(true);
	}
    }
    static {camtypes.put("bad", FreeCam.class);}

    /* cam: the default camera, `:cam default`. An orbit around the player on the middle-button drag and the
     * wheel, like "bad" (FreeCam), with what a player of any third-person game expects of one -- each an
     * option in Options -> Camera, read live off the statics above:
     *   - a proportional zoom (dcamzoom): 15% a notch, where a fixed step is a shove up close and
     *     imperceptible far out;
     *   - a fixed VERTICAL field of view (dcamfov), the horizontal derived from the aspect, so a wider screen
     *     sees more to the sides instead of less above and below;
     *   - collision with the ground (dcamgnd) and with the objects that block a walker (dcamobj): the eye is
     *     pulled in at once and let back out smoothly;
     *   - first person past the closest zoom (dcamfp), and tilting below the horizon to look up (dcamup).
     * It also remembers where it was -- distance, tilt and turn -- across logins. That has no option: it is
     * what a camera setting is. */
    public class DefaultCam extends Camera {
	/* The pivot stands this far above the ground under the player -- about head height, which is where
	 * first person puts the eye. */
	private static final float PIVOT = 15f;
	/* The closest a third-person eye comes. Past FPIN, with first person on, it goes to distance 0; one
	 * notch out of first person brings it back at FPOUT. */
	private static final float MINDIST = 5f, FPIN = 6f, FPOUT = 8f;
	/* Where the eye stands when no distance is stored, or the stored one cannot be used. */
	private static final float DEFDIST = 50f;
	/* The farthest the camera's arithmetic can carry -- a limit of float, not of the game. The projection
	 * multiplies the distance by itself (Projection.makefrustum's 2*far*near is d*d/40), and so do the
	 * inverses the sky and the ground-less click take of the view: past sqrt(Float.MAX_VALUE) that
	 * overflows, the view goes non-finite, and an eased NaN never eases back. A zoom that would carry the
	 * target past it is refused; a stored one past it, or no number at all, is a mistake and heals to
	 * DEFDIST. The literal is sqrt(Float.MAX_VALUE) rounded down to a float: a static in this inner class
	 * must be a constant. */
	private static final float FINITE = 1.8446743E19f;
	/* The model is withheld below this distance -- the distance actually used, so it vanishes as the eye
	 * reaches the head, and also when a wall or the ground has pushed the eye up against it. */
	private static final float FPHIDE = 3f;
	/* How far the eye keeps from the ground and from objects. The near plane is 1 unit out and half a
	 * unit wide, so anything closer shows their inside. */
	private static final float CLEAR = 3f;
	private static final float MINELEV = -(float)Math.PI / 3f, MAXELEV = (float)Math.PI / 2f;
	private static final float MINFOV = 20f, MAXFOV = 110f;

	private float dist, tdist, elev, telev, angl, tangl;
	private Coord dragorig = null;
	private float elevorig, anglorig;
	private final float pi2 = (float)(Math.PI * 2);
	private Coord3f cc = null;
	/* The distance the eye actually stands at -- dist, pulled in by what is in the way. Negative until the
	 * first tick. `free` while nothing is in the way and it has caught up, so that it then follows dist
	 * exactly and a zoom is not smoothed twice. `clear` is how long the way out has stayed open. */
	private float cdist = -1;
	private boolean free = false;
	private float clear = 0;
	/* The distance moves are each an ease-out, reaching 95% of the way in three time constants, and all of
	 * them are paced by the one the player sets (dcamzsmooth, hundredths of a second): the wheel's glide, and
	 * an object's pull-in -- so a trunk crossing the line is a swoop at the pace of a zoom, not a cut. The
	 * release is RELK times slower, and starts only once the way has stayed open for RELHOLD seconds: a line
	 * brushing an edge opens and closes from frame to frame, and a release on every opening is what bounced. */
	private static final float RELK = 2.3f, RELHOLD = 0.3f;
	/* The ground's own limit on the eye, from the last room(). The ground is continuous -- it moves with the
	 * tilt and the step, never a jump -- so it is a hard ceiling rather than an eased target: eased, a tilt
	 * down toward it would carry the eye under the terrain for as long as the ease lags. Only the objects,
	 * which do cross the line in one frame, are eased. */
	private float groom = Float.MAX_VALUE;

	/* How much of the remaining way an ease with time constant `t` covers in `dt`; all of it for none. */
	private float ease(double dt, float t) {
	    return((t <= 0) ? 1f : (1f - (float)Math.exp(-dt / t)));
	}

	public DefaultCam() {
	    dist = tdist = (float)Utils.getprefd("dcamdist", DEFDIST);
	    elev = telev = (float)Utils.getprefd("dcamelev", Math.PI / 4);
	    angl = tangl = (float)Utils.getprefd("dcamangl", 0);
	    /* A stored angle that is no number would hang tick()'s wrap loop, and a stored tilt would carry
	     * its NaN into the view. */
	    tangl = Float.isFinite(tangl) ? (tangl % pi2) : 0f;
	    if(!Float.isFinite(telev))
		telev = (float)Math.PI / 4;
	    angl = tangl;
	    bound();
	    dist = tdist;
	    elev = telev;
	    resized();
	}

	/* What the options allow of the targets: a stored place, or one the panel has just ruled out. */
	private void bound() {
	    if(!((tdist >= 0) && (tdist <= FINITE)))   // NaN, +-Infinity, negative, unprojectable
		tdist = DEFDIST;
	    if(!dcamfp && (tdist < MINDIST))
		tdist = MINDIST;
	    if(dcamfp && (tdist > 0) && (tdist < MINDIST))
		tdist = MINDIST;
	    /* Below the horizon the eye drops behind the player and toward the ground. With ground collision
	     * on it comes to rest against the head; off, it goes under the terrain -- a view of its own, and
	     * the player's to choose, so the two options stay independent. */
	    float lo = dcamup ? MINELEV : 0f;
	    if(telev < lo) telev = lo;
	    if(telev > MAXELEV) telev = MAXELEV;
	}

	private void save() {
	    Utils.setprefd("dcamdist", tdist);
	    Utils.setprefd("dcamelev", telev);
	    Utils.setprefd("dcamangl", tangl);
	}

	/* Every tick, not only on a resize: the field of view is a live option. Camera's own constructor calls
	 * this before this class's fields are set, which is why it reads nothing but the statics and sz. */
	private void setproj() {
	    float aspect = ((float)sz.y) / ((float)sz.x);
	    float fov = Math.max(MINFOV, Math.min(dcamfov, MAXFOV));
	    float fy = (float)Math.tan(Math.toRadians(fov / 2));
	    /* cam: the far plane follows the distance, as FreeCam's does: fixed at 2000, a
	     * camera zoomed back past it clipped the ground and everything went black. Unchanged up close --
	     * 2000 until the eye is 200 out -- and the near plane rises with it only past that, so first
	     * person keeps its one unit. The frustum is given at the near plane, so fy scales with it. */
	    float d = Math.max(cdist, 0f);
	    float near = Math.max(1f, d / 200f);
	    float far = Math.max(2000f, (d * 2.5f) + 1500f);
	    /* addon: and past the view distance while it is on. The recalled ground reaches recallrange
	     * grids and the fill margin beyond, around the character, and is seen corner-on: a far plane
	     * short of that clips what the client has read and meshed. */
	    if(recallon)
		far = Math.max(far, d + recallreach());
	    fy *= near;
	    proj = Projection.frustum(-fy / aspect, fy / aspect, -fy, fy, near, far);
	}

	public void resized() {
	    setproj();
	}

	public boolean firstperson() {
	    return((cdist >= 0) && (cdist < FPHIDE));
	}

	public void tick(double dt) {
	    bound();
	    float cf = (1f - (float)Math.pow(500, -dt * 3));
	    angl = angl + ((tangl - angl) * cf);
	    while(angl > pi2) {angl -= pi2; tangl -= pi2; anglorig -= pi2;}
	    while(angl < 0)   {angl += pi2; tangl += pi2; anglorig += pi2;}
	    if(Math.abs(tangl - angl) < 0.0001) angl = tangl;

	    elev = elev + ((telev - elev) * cf);
	    if(Math.abs(telev - elev) < 0.0001) elev = telev;

	    float zt = dcamzsmooth / 100f;
	    dist = dist + ((tdist - dist) * ease(dt, zt));
	    if(Math.abs(tdist - dist) < 0.001) dist = tdist;

	    Coord3f mc = getcc().invy();
	    if((cc == null) || (Math.hypot(mc.x - cc.x, mc.y - cc.y) > 250))
		cc = mc;
	    else
		cc = cc.add(mc.sub(cc).mul(cf));
	    Coord3f pivot = cc.add(0.0f, 0.0f, PIVOT);
	    float room = room(pivot, dist);
	    boolean hit = room < dist;
	    if((cdist < 0) || (!hit && free)) {
		/* Nothing in the way and caught up: the eye is where the (already eased) zoom puts it. */
		cdist = room;
	    } else if(room < cdist) {
		clear = 0;
		cdist = cdist + ((room - cdist) * ease(dt, zt));
	    } else if(room > cdist) {
		clear += (float)dt;
		if(clear >= RELHOLD)
		    cdist = cdist + ((room - cdist) * ease(dt, zt * RELK));
	    }
	    if(Math.abs(room - cdist) < 0.01)
		cdist = room;
	    if(cdist > groom)
		cdist = groom;
	    free = !hit && (cdist == room);
	    setproj();
	    view = haven.render.Camera.pointed(pivot, cdist, elev, angl);
	}

	/* How far out along the eye's own line, up to `want`, the eye can stand before the ground or an object
	 * comes within CLEAR of it. */
	private float room(Coord3f pivot, float want) {
	    groom = Float.MAX_VALUE;
	    if((want <= 0) || !(dcamgnd || dcamobj))
		return(want);
	    Coord3f dir = haven.render.Camera.makepointed(new Matrix4f(), pivot, 1f, elev, angl).invert()
		.mul4(Coord3f.o).sub(pivot);
	    float lim = want;
	    if(dcamgnd) {
		lim = ground(pivot, dir, want);
		if(lim < want)
		    groom = lim;
	    }
	    if(dcamobj) {
		/* The camera works y-inverted (getcc().invy()), the objects do not. */
		lim = io.brodgar.camera.Obstruction.room(glob.oc, pivot.invy(), dir.invy(), lim, player(), CLEAR);
	    }
	    return(lim);
	}

	/* The ground is sampled along the line, then the crossing bisected, so the eye slides along a slope
	 * instead of stepping. Ground that is not loaded is not in the way. */
	private float ground(Coord3f pivot, Coord3f dir, float want) {
	    int n = Math.max(8, Math.min(64, (int)(want / 2)));
	    float lo = 0;
	    for(int i = 1; i <= n; i++) {
		float t = (want * i) / n;
		if(blocked(pivot, dir, t)) {
		    float hi = t;
		    for(int j = 0; j < 5; j++) {
			float mid = (lo + hi) / 2;
			if(blocked(pivot, dir, mid))
			    hi = mid;
			else
			    lo = mid;
		    }
		    return(lo);
		}
		lo = t;
	    }
	    return(want);
	}

	private boolean blocked(Coord3f pivot, Coord3f dir, float t) {
	    Coord3f p = pivot.add(dir.mul(t));
	    /* Ground the cache does not hold is not in the way -- and must not be ASKED for: getcz() on an
	     * absent grid puts a map request on the wire and throws, and past the streamed area that was up
	     * to 64 of each a frame. groundheld() is the same four corners getcz() reads, looked up quietly. */
	    if(!glob.map.groundheld(Coord2d.of(p.x, -p.y)))
		return(false);
	    try {
		return(p.z < glob.map.getcz(p.x, -p.y) + CLEAR);
	    } catch(Loading e) {
		return(false);   // the grid was trimmed between the two reads
	    }
	}

	public float angle() {
	    return(angl);
	}

	public boolean click(Coord c) {
	    elevorig = elev;
	    anglorig = angl;
	    dragorig = c;
	    return(true);
	}

	public void drag(Coord c) {
	    telev = elevorig - (invdy(c.y - dragorig.y) / 100.0f);
	    tangl = anglorig + (invdx(c.x - dragorig.x) / 100.0f);
	    bound();
	}

	public void release() {
	    save();
	}

	public boolean wheel(MouseWheelEvent ev) {
	    float d = tdist;
	    if(d <= 0) {
		d = (ev.s > 0) ? FPOUT : 0;
	    } else {
		d = dcamzoom ? (d * (float)Math.pow(1.15, ev.s)) : (d + (float)(ev.s * 25));
		if(!(d <= FINITE))   // also NaN: the step is refused, the notch does nothing
		    return(true);
		/* Only a zoom IN goes to first person: out of MINDIST the first notch can land short of FPIN. */
		if(dcamfp && (ev.s < 0) && (d < FPIN))
		    d = 0;
		else if(d < MINDIST)
		    d = MINDIST;
	    }
	    tdist = d;
	    save();
	    return(true);
	}

	public String stats() {
	    return(String.format("%.1f (%.1f) %.2f %.2f", dist, cdist, elev, angl));
	}
    }
    static {camtypes.put("default", DefaultCam.class);}
    
    public class OrthoCam extends Camera {
	public boolean exact = true;
	protected float dfield = (float)(100 * Math.sqrt(2));
	protected float dist = 500.0f;
	protected float elev = (float)Math.PI / 6.0f;
	protected float angl = -(float)Math.PI / 4.0f;
	protected float field = dfield;
	private Coord dragorig = null;
	private float anglorig;
	protected Coord3f cc, jc;

	/* cam: (F4, specs/rts/plan.md) where the camera looks. Every shipped camera looks at the
	 * player and at nothing else, and this is the one line that said so -- factored out so that a
	 * camera can look somewhere else without reimplementing the smoothing, the isometric snap and
	 * the pixel-exact correction below. */
	protected Coord3f camcc() {
	    return(getcc().invy());
	}

	public void tick2(double dt) {
	    this.cc = camcc();
	}

	public void tick(double dt) {
	    tick2(dt);
	    float aspect = ((float)sz.y) / ((float)sz.x);
	    Matrix4f vm = haven.render.Camera.makepointed(new Matrix4f(), cc.add(camoff).add(0.0f, 0.0f, 15f), dist, elev, angl);
	    if(exact) {
		if(jc == null)
		    jc = cc;
		float pfac = rsz.x / (field * 2);
		Coord3f vjc = vm.mul4(jc).mul(pfac);
		Coord3f corr = new Coord3f(Math.round(vjc.x) - vjc.x, Math.round(vjc.y) - vjc.y, 0).div(pfac);
		if((Math.abs(vjc.x) > 500) || (Math.abs(vjc.y) > 500))
		    jc = null;
		vm = Location.makexlate(new Matrix4f(), corr).mul1(vm);
	    }
	    view = new haven.render.Camera(vm);
	    proj = Projection.ortho(-field, field, -field * aspect, field * aspect, 1, 5000);
	}

	public float angle() {
	    return(angl);
	}

	public boolean click(Coord c) {
	    anglorig = angl;
	    dragorig = c;
	    return(true);
	}

	public void drag(Coord c) {
	    angl = anglorig + (invdx(c.x - dragorig.x) / 100.0f);
	    angl = angl % ((float)Math.PI * 2.0f);
	}

	public String stats() {
	    return(String.format("%.1f %.2f %.2f %.1f", dist, elev / Math.PI, angl / Math.PI, field));
	}
    }

    public static KeyBinding kb_camleft  = KeyBinding.get("cam-left",  KeyMatch.forcode(KeyEvent.VK_LEFT, 0));
    public static KeyBinding kb_camright = KeyBinding.get("cam-right", KeyMatch.forcode(KeyEvent.VK_RIGHT, 0));
    public static KeyBinding kb_camin    = KeyBinding.get("cam-in",    KeyMatch.forcode(KeyEvent.VK_UP, 0));
    public static KeyBinding kb_camout   = KeyBinding.get("cam-out",   KeyMatch.forcode(KeyEvent.VK_DOWN, 0));
    public static KeyBinding kb_camreset = KeyBinding.get("cam-reset", KeyMatch.forcode(KeyEvent.VK_HOME, 0));
    public class SOrthoCam extends OrthoCam {
	private Coord dragorig = null;
	private float anglorig;
	private float tangl = angl;
	private float tfield = field;
	private boolean isometric = true;
	private final float pi2 = (float)(Math.PI * 2);
	private double tf = 1.0;

	public SOrthoCam(String... args) {
	    PosixArgs opt = PosixArgs.getopt(args, "enift:Z:");
	    for(char c : opt.parsed()) {
		switch(c) {
		case 'e':
		    exact = true;
		    break;
		case 'n':
		    exact = false;
		    break;
		case 'i':
		    isometric = true;
		    break;
		case 'f':
		    isometric = false;
		    break;
		case 't':
		    tf = Double.parseDouble(opt.arg);
		    break;
		case 'Z':
		    field = tfield = dfield = Float.parseFloat(opt.arg);
		    break;
		}
	    }
	}

	public void tick2(double dt) {
	    dt *= tf;
	    float cf = 1f - (float)Math.pow(500, -dt);
	    Coord3f mc = camcc();   // cam: (F4) -- was getcc().invy()
	    if((cc == null) || (Math.hypot(mc.x - cc.x, mc.y - cc.y) > 250))
		cc = mc;
	    else if(!exact || (mc.dist(cc) > 2))
		cc = cc.add(mc.sub(cc).mul(cf));

	    angl = angl + ((tangl - angl) * cf);
	    while(angl > pi2) {angl -= pi2; tangl -= pi2; anglorig -= pi2;}
	    while(angl < 0)   {angl += pi2; tangl += pi2; anglorig += pi2;}
	    if(Math.abs(tangl - angl) < 0.001)
		angl = tangl;
	    else
		jc = cc;

	    field = field + ((tfield - field) * cf);
	    if(Math.abs(tfield - field) < 0.1)
		field = tfield;
	    else
		jc = cc;
	}

	public boolean click(Coord c) {
	    anglorig = angl;
	    dragorig = c;
	    return(true);
	}

	public void drag(Coord c) {
	    tangl = anglorig + (invdx(c.x - dragorig.x) / 100.0f);
	}

	public void release() {
	    if(isometric && (tfield > 100))
		tangl = (float)(Math.PI * 0.5 * (Math.floor(tangl / (Math.PI * 0.5)) + 0.5));
	}

	private void chfield(float nf) {
	    tfield = nf;
	    tfield = Math.max(Math.min(tfield, sz.x * (float)Math.sqrt(2) / 8f), 50);
	    if(tfield > 100)
		release();
	}

	public boolean wheel(MouseWheelEvent ev) {
	    chfield(tfield + (float)ev.s * 10);
	    return(true);
	}

	public boolean keydown(KeyDownEvent ev) {
	    if(kb_camleft.key().match(ev)) {
		tangl = (float)(Math.PI * 0.5 * (Math.floor((tangl / (Math.PI * 0.5)) - 0.51) + 0.5));
		return(true);
	    } else if(kb_camright.key().match(ev)) {
		tangl = (float)(Math.PI * 0.5 * (Math.floor((tangl / (Math.PI * 0.5)) + 0.51) + 0.5));
		return(true);
	    } else if(kb_camin.key().match(ev)) {
		chfield(tfield - 50);
		return(true);
	    } else if(kb_camout.key().match(ev)) {
		chfield(tfield + 50);
		return(true);
	    } else if(kb_camreset.key().match(ev)) {
		tangl = angl + (float)Utils.cangle(-(float)Math.PI * 0.25f - angl);
		chfield(dfield);
		return(true);
	    }
	    return(false);
	}
    }
    static {camtypes.put("ortho", SOrthoCam.class);}

    /* cam: (F4, specs/rts/plan.md) the RTS camera, `:cam rts`. It is an SOrthoCam in every respect --
     * the same isometric snap, the same wheel zoom, the same rotation on the arrow keys -- except that
     * it has a centre of its own instead of being bolted to the player. That is the whole difference
     * between a camera you play a character with and one you command a group with.
     *
     * It belongs to no mode: it is one of the client's cameras, installed by name like any other, and
     * the RTS mode merely happens to install it. So it answers the client's own cam-* bindings and
     * nothing else -- the keys the mode owns are dispatched by io.brodgar.session.Control, which
     * MapView.keydown already runs ahead of the camera.
     *
     * The middle button pans instead of rotating: rotation is on the arrow keys already, and an RTS
     * without panning is not one. The pan solves the screen delta back into world units through the
     * view's OWN projection (three probes and a 2x2 inverse) rather than by rebuilding the camera's
     * trigonometry -- so it stays exact at any angle, elevation or zoom, and cannot drift out of
     * agreement with what is actually on screen. */
    public class RTSCam extends FreeCam {
	private Coord2d center = null;      // null = follow the player, exactly as FreeCam does
	private Coord2d dragorig = null;
	private Coord dragsc = null;
	private boolean rotating = false;

	public RTSCam(String... args) {
	    super();
	}

	private float lastz = 0;

	protected Coord3f camcc() {
	    Coord2d c = this.center;
	    if(c == null)
		return(super.camcc());
	    /* This must NOT throw Loading. MapView.draw turns a camera Loading into a black screen and
	     * "Waiting for map data...", which is right for a camera bolted to a character -- it cannot
	     * be anywhere the player has not been. A free camera can, and routinely is: panned over a
	     * merged patch, the ANCHOR has no map there at all and never will. So ask the session that
	     * does have that ground, and failing that keep the last height rather than the whole view. */
	    try {
		Coord3f p = glob.map.getzp(c);
		lastz = p.z;
		return(p.invy());
	    } catch(Loading e) {
		lastz = (float)io.brodgar.session.Sessions.groundz(c, lastz);
		return(new Coord3f((float)c.x, -(float)c.y, lastz));
	    }
	}

	/** Where the camera is looking now, whether or not it has been panned. */
	public Coord2d center() {
	    Coord2d c = this.center;
	    if(c != null)
		return(c);
	    try {
		Coord3f p = getcc();
		return(Coord2d.of(p.x, p.y));
	    } catch(Loading e) {
		return(null);
	    }
	}

	public void focus(Coord2d c) {this.center = c;}
	public void follow()         {this.center = null;}

	/* cam: the pan is the one place this camera holds that is a SETTING and not a cache, so it is
	 * the one Camera.restate cannot simply drop. It is carried over translated: a panned camera
	 * looking at a patch of ground goes on looking at that same patch when the screen changes
	 * hands, which is what one camera across the characters means. Untranslatable -- the two
	 * sessions share no ground and `off` is null -- and it falls back to following the character
	 * this view draws, since a coordinate from another login would point at nowhere in particular. */
	public void restate(Camera from, Coord2d off) {
	    super.restate(from, off);
	    if((off != null) && (from instanceof RTSCam)) {
		Coord2d c = ((RTSCam)from).center;
		this.center = (c == null) ? null : c.add(off);
	    }
	}

	public boolean click(Coord sc) {
	    /* Ctrl keeps FreeCam's own gesture -- rotate and elevate -- because this camera is that camera
	     * in every other respect and there is nowhere else to put it. Bare drag pans.
	     *
	     * Hard-wired to a modifier rather than a rebindable id, because the keybind panel cannot express
	     * one: KeyMatch.Capture.handle refuses VK_SHIFT/VK_CONTROL/VK_ALT/VK_META/VK_WINDOWS, and that
	     * refusal is what keeps the key grab open across the modifier press so the chord that follows it
	     * can be captured at all. A binding could therefore only ever hold a NON-modifier key, which is
	     * the wrong shape for a hold-while-dragging gesture.
	     *
	     * No modifier collides here: mousedown sends ev.b == 2 straight to camera.click with no modifier
	     * branch and no fallthrough, so the middle button on this widget is the camera and nothing else.
	     * The other Ctrl gestures in reach are on different events -- StdPlace.rotate is Ctrl and the
	     * wheel TURNING while placing, and the RTS marquee's additive select (io.brodgar.session.Control)
	     * takes Shift or Ctrl on buttons 1 and 3. Read once, at the press, so letting go mid-drag does
	     * not change what the drag is already doing. */
	    rotating = (ui.modflags() & UI.MOD_CTRL) != 0;
	    if(rotating)
		return(super.click(sc));
	    dragsc = sc;
	    dragorig = center();
	    return(true);
	}

	public void drag(Coord sc) {
	    if(rotating) {
		super.drag(sc);
		return;
	    }
	    Coord2d o = dragorig;
	    if((o == null) || (dragsc == null))
		return;
	    Coord2d d = unproject(o, sc.sub(dragsc));
	    if(d != null)
		this.center = o.sub(d);   // the ground follows the cursor, so the centre moves against it
	}

	public void release() {
	    if(rotating)
		super.release();
	    rotating = false;
	}

	/** The world delta that would move a point at {@code at} by {@code dsc} pixels on this screen. */
	private Coord2d unproject(Coord2d at, Coord dsc) {
	    Coord3f p0 = screenxf(at), px = screenxf(at.add(1, 0)), py = screenxf(at.add(0, 1));
	    if((p0 == null) || (px == null) || (py == null))
		return(null);
	    double a = px.x - p0.x, b = py.x - p0.x, c = px.y - p0.y, d = py.y - p0.y;
	    double det = (a * d) - (b * c);
	    if(Math.abs(det) < 1e-9)
		return(null);
	    return(Coord2d.of(((d * dsc.x) - (b * dsc.y)) / det,
			      ((a * dsc.y) - (c * dsc.x)) / det));
	}

	/* cam: (F4) the frustum follows the distance.
	 *
	 * Camera.resized() fixes the far plane at 2000, which is generous for a camera bolted to a
	 * character and is the entire world for one that is not: pull back past it and everything --
	 * ground included -- is clipped, and the screen goes black. It is not a culling setting
	 * anywhere, it is the projection, so no amount of draw-distance tuning would have touched it.
	 * The near plane rises with the distance too, or the depth buffer would lose all its precision
	 * to the first ten metres. */
	private void setproj() {
	    float aspect = ((float)sz.y) / ((float)sz.x);
	    float near = Math.max(1f, dist / 200f);
	    /* The frustum rectangle is given AT THE NEAR PLANE -- makefrustum's scale term is
	     * 2*near/(right-left) -- so `field` is not an angle, it is a size, and holding it fixed
	     * while the near plane moves changes the field of view by exactly that ratio. Scaling it
	     * with `near` is what keeps the angle constant; the shipped cameras get away with the
	     * constant 0.5f only because their near plane never moves off 1. */
	    float field = 0.5f * near;
	    float far = (dist * 4f) + 5000f;
	    /* addon: and past the view distance while it is on, as the default camera's is. */
	    if(recallon)
		far = Math.max(far, dist + recallreach());
	    proj = Projection.frustum(-field, field, -aspect * field, aspect * field, near, far);
	}

	public void resized() {
	    super.resized();
	    setproj();
	}

	public void tick(double dt) {
	    super.tick(dt);
	    setproj();
	}

	/* Proportional, not a fixed step: 25 units a notch is a shove up close and imperceptible far
	 * out, which is what makes pulling back feel like it has a wall in front of it. */
	public boolean wheel(MouseWheelEvent ev) {
	    zoom((float)Math.pow(1.15, ev.s));
	    return(true);
	}

	private void zoom(float f) {
	    tdist = Math.max(5f, Math.min(tdist * f, 20000f));
	}

	public boolean keydown(KeyDownEvent ev) {
	    if(kb_camreset.key().match(ev)) {
		follow();
		return(true);
	    }
	    /* FreeCam has no keyboard at all -- its rotation is a drag and nothing else. An RTS camera
	     * needs turning without giving up the mouse, and these are the client's own rebindable
	     * camera bindings, so they are where a player would already look for it. */
	    if(kb_camleft.key().match(ev)) {
		tangl -= (float)(Math.PI / 8);
		return(true);
	    }
	    if(kb_camright.key().match(ev)) {
		tangl += (float)(Math.PI / 8);
		return(true);
	    }
	    if(kb_camin.key().match(ev)) {
		zoom(1f / 1.4f);
		return(true);
	    }
	    if(kb_camout.key().match(ev)) {
		zoom(1.4f);
		return(true);
	    }
	    return(super.keydown(ev));
	}

	public String stats() {
	    return(String.format("%.0f %.2f%s", dist, angl / Math.PI, (center == null) ? " follow" : " free"));
	}
    }
    static {camtypes.put("rts", RTSCam.class);}

    @RName("mapview")
    public static class $_ implements Factory {
	public Widget create(UI ui, Object[] args) {
	    Coord sz = UI.scale((Coord)args[0]);
	    Coord2d mc = ((Coord)args[1]).mul(posres);
	    long pgob = -1;
	    if(args.length > 2)
		pgob = Utils.uiv(args[2]);
	    return(new MapView(sz, ui.sess.glob, mc, pgob));
	}
    }
    
    public MapView(Coord sz, Glob glob, Coord2d cc, long plgob) {
	super(sz);
	this.glob = glob;
	this.cc = cc;
	this.plgob = plgob;
	glob.plgob = plgob;   // addon: (terrain loading) -- see Glob.plgob
	basic.add(new Outlines(false));
	basic.add(new io.brodgar.addon.OutlineRing());   // addon: (165.1) the rings of gob:outline, over the scene
	this.gobs = new Gobs();
	this.terrain = new Terrain();
	this.clickmap = new ClickMap();
	setcanfocus(true);
	/* rts: a member's view is built but never enters the render tree (F0, specs/rts/plan.md).
	 * That is not cosmetic. MapRaster.Grid.tick() is a no-op while its node has no slot, and Gobs
	 * registers its OCache callback only when it is added -- so this one branch is the whole
	 * difference between a dormant session costing network and one meshing terrain, building gob
	 * sprites and rasterizing a click-map for a picture nobody will ever look at. The voice channel
	 * follows the view that is drawn for the same reason. Promoting a member to anchor (F5) is what
	 * will need the inverse of this. */
	this.dormant = io.brodgar.session.Sessions.dormant(glob);
	/* addon: (074.3) OUTSIDE the gate, and it is the addon layer's whole model that puts it there. A
	 * session that reaches the world while another holds the screen is dormant right here, so gating
	 * this would mean SessionEnteredWorld never fired for it -- not on the tab that draws it later,
	 * not ever, because a constructor runs once. An addon is the client's now and hears about every
	 * session, drawn or not; what is gated below is the SCENE, which is a different question. The call
	 * raises a flag and returns (073.1: the scene's own glob says whose world it is, since this widget
	 * has no ui yet), so a dormant session pays one field write. */
	io.brodgar.addon.AddonManager.attach(this, glob);
	if(!dormant)
	    attachscene();
    }

    // rts: (F0) the scene's own slots, so that not attaching them is expressible -- and (F5) reversible.
    private boolean dormant;
    private RenderTree.Slot s_gobs = null, s_terrain = null, s_clickmap = null;

    private void attachscene() {
	if(s_gobs == null)     s_gobs = basic.add(gobs);
	if(s_terrain == null)  s_terrain = basic.add(terrain);
	if(s_clickmap == null) s_clickmap = clmaptree.add(clickmap);
    }

    private void detachscene() {
	/* The merged member patches are the anchor's business and nobody else's: a dormant view has no
	 * frame of reference to hang them in and nothing to draw them to. Dropped whole; sessiontick()
	 * builds them again from scratch if this view is ever promoted back. */
	for(SessionView fv : sessionviews.values())
	    fv.remove();
	sessionviews.clear();
	droprecall();   // 068.2: a dormant view draws no ground of its own and none it remembers
	if(s_gobs != null)     {s_gobs.remove();     s_gobs = null;}
	if(s_terrain != null)  {s_terrain.remove();  s_terrain = null;}
	if(s_clickmap != null) {s_clickmap.remove(); s_clickmap = null;}
    }

    /** rts: is this the view of a session the client holds but does not draw? (F0) */
    public boolean dormant() {
	return(dormant);
    }

    /**
     * rts: (F5) become, or stop being, the view that is drawn.
     *
     * <p>The scene is torn out and rebuilt rather than hidden, because "in a render tree" is exactly
     * what decides whether terrain is meshed at all — the same fact that makes a dormant session cheap
     * (F0) is what makes this switch cost something. Promotion re-meshes everything in view, which is
     * the hitch this phase exists to measure.
     *
     * <p>The addon engine needs no moving at all: it is per session already, attached from
     * {@code Sessions.Member.start} the moment that session's {@code UI} exists, so the screen changing
     * fires {@code SessionSelected} and rebinds nothing. A voice link (addon: 143.1, {@code hafen.voice()})
     * follows the screen the same way, by asking which view is drawn on every read rather than holding one.
     */
    public void dormant(boolean d) {
	if(d == dormant)
	    return;
	dormant = d;
	if(d) {
	    endcamdrag();   // rts: the screen changed hands mid-drag -- see endcamdrag
	    detachscene();
	} else {
	    attachscene();
	}
    }
    
    protected void envdispose() {
	if(smap != null) {
	    smap.dispose(); smap = null;
	    slist.dispose(); slist = null;
	}
	super.envdispose();
    }

    public void dispose() {
	if(s_gobs != null) {   // rts: a dormant view never attached its scene (F0)
	    s_gobs.remove();
	    s_gobs = null;
	}
	clmaplist.dispose();
	clobjlist.dispose();
	droprecall();
	if(recalllod != null)   // addon: the far ground's meshes and textures are this view's own
	    recalllod.dispose();
	io.brodgar.ambience.Ambience.disposed(this);   // addon: ambience -- the view's entry goes with the view
	super.dispose();
    }

    public boolean visol(String tag) {
	synchronized(oltags) {
	    return(oltags.containsKey(tag));
	}
    }

    public void enol(String tag) {
	synchronized(oltags) {
	    oltags.put(tag, oltags.getOrDefault(tag, 0) + 1);
	}
    }

    public void disol(String tag) {
	synchronized(oltags) {
	    Integer rc = oltags.get(tag);
	    if((rc != null) && (--rc > 0))
		oltags.put(tag, rc);
	    else
		oltags.remove(tag);;
	}
    }

    private final Gobs gobs;
    private class Gobs implements RenderTree.Node, OCache.ChangeCallback {
	/* rts: (F7, specs/rts/plan.md) the Glob is a constructor argument now -- it was `glob`, this
	 * view's own, and nothing else. A member's objects are rendered into this same scene by a
	 * second instance reading the member's Glob, so the field had to stop being a constant. */
	final Glob g;
	final OCache oc;
	final Map<Gob, Loader.Future<?>> adding = new HashMap<>();
	final Map<Gob, RenderTree.Slot> current = new HashMap<>();
	RenderTree.Slot slot;
	private double lastrec = 0;   // addon: (117.2) the reconcile's own timer, per instance

	Gobs() {this(glob);}

	Gobs(Glob g) {
	    this.g = g;
	    this.oc = g.oc;
	}


	/* rts: (F7) a gob this instance must not draw. Always false for the view's own objects; a
	 * member's instance uses it to yield anything the anchor is already drawing, so the overlap
	 * between two sessions' worlds is rendered once, not twice. */
	boolean skipgob(Gob ob) {
	    return(false);
	}

	/* addon: (117.2) does THIS view hold this object? One predicate, because the reconcile below asks it
	 * from both halves and a view that answered one rule when adding and another when evicting would add
	 * and evict the same gob for ever. The base answers with skipgob alone; SessionGobs extends it. */
	boolean want(Gob ob) {
	    return(!skipgob(ob));
	}

	private void addgob(Gob ob) {
	    RenderTree.Slot slot = this.slot;
	    if(slot == null)
		return;
	    synchronized(ob) {
		synchronized(this) {
		    if(!adding.containsKey(ob))
			return;
		}
		if(skipgob(ob)) {   // rts: (F7)
		    synchronized(this) {adding.remove(ob);}
		    return;
		}
		RenderTree.Slot nslot;
		try {
		    nslot = slot.add(ob.placed);
		} catch(RenderTree.SlotRemoved e) {
		    /* Ignore here as there is a harmless remove-race
		     * on disposal. */
		    return;
		} catch(Loading l) {
		    // addon: (117.2) Loading goes on escaping, and it has to leave BEFORE the arm below --
		    //        it is a RuntimeException itself. Loader.Future catches it, waits on it and re-runs
		    //        the whole task, so an object whose model is still streaming is parked rather than
		    //        dropped: that parking IS the retry, and there is no other one.
		    throw(l);
		} catch(RuntimeException e) {
		    // addon: (117.2) ...and anything else is a dropped add, which was for ever. added(Gob) defers
		    //        through Loader.defer(Runnable, T) -- the capex = false overload -- so a RuntimeException
		    //        was recorded by the Future and rethrown out of run(), killing the Loader thread with
		    //        this gob still parked in `adding`. It never reached `current`, nothing retried it and
		    //        Gobs had no reconcile, so the object stayed in the OCache, unhidden, and out of the
		    //        scene until the whole set was rebuilt -- the player's own character invisible while
		    //        everything else drew. Take it out of `adding` so tick()'s reconcile offers it again,
		    //        and say which object it was rather than letting it be silently missing.
		    synchronized(this) {adding.remove(ob);}
		    new Warning(e, String.format("gob %d (%s) could not be added to the scene", ob.id, obres(ob))).issue();
		    return;
		}
		synchronized(this) {
		    if(adding.remove(ob) != null)
			current.put(ob, nslot);
		    else
			nslot.remove();
		}
	    }
	    dedupe(ob);   // rts: outside both monitors held here -- it reaches into another Gobs and takes its
	}

	/* rts: the merged views reconcile their dedupe on a quarter-second timer, which is right for
	 * geometry -- the boundary between two sessions' worlds moves at walking pace -- but not for an
	 * object the anchor has just this moment learned about. A member's copy of it is already in the
	 * tree, so for that quarter second BOTH copies are drawn and both tick: coincident geometry, and
	 * an effect that fires in the window is played twice. This view gaining a gob is the one event
	 * that changes the answer, so the copies go with it, and they go once the anchor's own is
	 * actually in the tree rather than when it was merely promised -- otherwise the object blinks
	 * out for however long its model takes to build. */
	void dedupe(Gob ob) {
	    for(SessionView fv : fvorder)
		fv.fgobs.drop(ob.id);
	}

	/* rts: this view's copy of an object somebody else has claimed.
	 *
	 * Under the gob's OWN monitor, which is not the one addgob was holding -- that one is the
	 * anchor's copy, and this is the member's, a different object. A gob's monitor is what TickList
	 * serializes its subtree on (GobState preps a Monitor of it), so an unsynchronized removal from
	 * a Loader thread tears the slot out from under a sprite's autotick, and the SlotRemoved that
	 * escapes TickList.tick kills the UI thread. Every other caller of removed(Gob) already holds
	 * it: OCache invokes its callbacks inside synchronized(ob), and tick()'s reconcile takes it
	 * around the eviction for the same reason. */
	void drop(long id) {
	    Gob ob = oc.getgob(id);
	    if(ob != null) {
		synchronized(ob) {
		    removed(ob);
		}
	    }
	}

	public void added(RenderTree.Slot slot) {
	    synchronized(this) {
		if(this.slot != null)
		    throw(new RuntimeException());
		this.slot = slot;
		synchronized(oc) {
		    for(Gob ob : oc) {
			if(!skipgob(ob))   // rts: (F7)
			    adding.put(ob, g.loader.defer(() -> addgob(ob), null));
		    }
		    oc.callback(this);
		}
	    }
	}

	public void removed(RenderTree.Slot slot) {
	    synchronized(this) {
		if(this.slot != slot)
		    throw(new RuntimeException());
		this.slot = null;
		oc.uncallback(this);
		Collection<Loader.Future<?>> tasks = new ArrayList<>(adding.values());
		adding.clear();
		for(Loader.Future<?> task : tasks)
		    task.restart();
		current.clear();
	    }
	}

	public void added(Gob ob) {
	    if(skipgob(ob))   // rts: (F7)
		return;
	    synchronized(this) {
		if(current.containsKey(ob))
		    return;
		adding.put(ob, g.loader.defer(() -> addgob(ob), null));
	    }
	}

	public void removed(Gob ob) {
	    RenderTree.Slot slot;
	    synchronized(this) {
		slot = current.remove(ob);
		if(slot == null) {
		    Loader.Future<?> t = adding.remove(ob);
		    if(t != null)
			t.restart();
		}
	    }
	    if(slot != null) {
		try {
		    slot.remove();
		} catch(RenderTree.SlotRemoved e) {
		    /* Ignore here as there is a harmless remove-race
		     * on disposal. */
		}
	    }
	}

	/* addon: (117.2) the scene against the OCache, both ways, on a slow timer. An object the cache holds
	 * and the view does not is added; an object the view holds and the cache no longer does is evicted.
	 *
	 * Neither half used to exist here, and the first is what turns a dropped add from a permanent loss
	 * into a quarter second of absence: addgob's new arm takes the gob out of `adding`, and this offers it
	 * again. The second was missing from SessionGobs too, which evicted on its own culling rule and never
	 * asked whether the cache still held the gob at all.
	 *
	 * Walking pace is the rate this has to keep up with, so 0.25s costs a few hundred map lookups a second
	 * and no more. The view's own snapshot is taken FIRST: a gob that was in `current` before the cache was
	 * read and is missing from it either left the cache in between -- where its own callback has already
	 * evicted it and this is idempotent -- or is genuinely stranded. Taken the other way round, a gob that
	 * arrived between the two reads would be evicted the moment it landed.
	 *
	 * `slot == null` is a view with no scene attached, whose `current` and `adding` were both cleared by
	 * removed(RenderTree.Slot). Reconciling one would queue a future per gob for addgob to drop on the
	 * floor, every quarter second, for as long as it stayed detached. */
	void tick() {
	    double now = Utils.rtime();
	    if(now - lastrec < 0.25)
		return;
	    lastrec = now;
	    if(slot == null)
		return;
	    List<Gob> mine;
	    synchronized(this) {
		mine = new ArrayList<>(current.keySet());
	    }
	    List<Gob> all = new ArrayList<>();
	    synchronized(oc) {
		for(Gob ob : oc)
		    all.add(ob);
	    }
	    /* Keyed on the Gob object, as `current` is, and never on the id: OCache.objs is a MultiMap, so one
	     * id can name several gobs, and getgob sees neither the ladd'ed collections nor which of them it
	     * would have to be. */
	    Set<Gob> held = new HashSet<>(all);
	    for(Gob ob : mine) {
		if(!held.contains(ob) || !want(ob)) {
		    /* Under the gob's own monitor, like every other caller of removed(Gob): TickList serializes
		     * a gob's subtree on it, and an unsynchronized slot removal tears it out from under a
		     * sprite's autotick. Nothing else is held here -- the two snapshots above are finished. */
		    synchronized(ob) {
			removed(ob);
		    }
		}
	    }
	    for(Gob ob : all) {
		if(!want(ob))
		    continue;
		boolean have;
		synchronized(this) {
		    have = current.containsKey(ob) || adding.containsKey(ob);
		}
		if(!have)
		    added(ob);
	    }
	}

	/* addon: (117.2) what to call an object in the warning above. A gob's only name is its Drawable's
	 * resource, which throws Loading before it resolves -- the last thing an error path may do. */
	private String obres(Gob ob) {
	    try {
		Drawable d = ob.getattr(Drawable.class);
		Resource res = (d == null) ? null : d.getres();
		return((res == null) ? "unnamed" : res.name);
	    } catch(RuntimeException e) {
		return("unnamed");
	    }
	}

	public Loading loading() {
	    synchronized(this) {
		if(adding.isEmpty())
		    return(null);
		for(Loader.Future<?> t : adding.values()) {
		    Loading l = t.lastload();
		    if(l != null)
			return(l);
		}
	    }
	    return(new Loading("Loading objects..."));
	}
    }

    private class MapRaster extends RenderTree.Node.Track1 {
	/* rts: (F7) an argument, for the same reason as Gobs.g above -- a member's ground is
	 * rasterized into this scene out of the member's own MCache. */
	final MCache map;
	Area area;
	Loading lastload = new Loading("Initializing map...");

	MapRaster() {this(glob.map);}

	MapRaster(MCache map) {
	    this.map = map;
	}

	/* rts: (F7) a cut this raster must not draw. A member's ground overlaps the anchor's
	 * wherever the two are near each other, and two identical meshes in one place is z-fighting,
	 * not a merge -- so the member yields every cut the anchor is already drawing. */
	boolean skipcut(Coord cc) {
	    return(false);
	}

	// addon: (120.3) are this raster's cuts the LIVE ground -- the ground grounddrawn() answers about, and
	//        the only ground a free hafen.virtual() entity may be standing on? A cut of one entering or
	//        leaving the scene is what wakes that layer's placement pass, and a raster whose cuts are not
	//        that ground wakes it for nothing. True by default, because every raster but one draws the
	//        ground the player is walking on and changes its cuts at walking pace; the remembered ground
	//        changes its own at panning pace, ticks at the frame rate, and answers false.
	boolean liveground() {
	    return(true);
	}

	// addon: which cuts the grids below walk each tick, and which of the cuts they hold may stay: the whole
	//        of `area` by default. A raster whose cuts are a sparse set of its own walks that set instead -- the
	//        remembered ground holds grids around the character and around where the camera looks, which can
	//        be a hundred grids apart, and the rectangle around both is a million cuts to walk every tick.
	Iterable<Coord> walk() {
	    return(area);
	}

	boolean holds(Coord cc) {
	    return(area.contains(cc));
	}

	// addon: the Defer priority a cut of this raster is asked for at while it loads: upstream's 5 by default. A
	//        raster holding ground ahead of the view asks less for what the view does not show (RecallTerrain).
	int loadprio(Coord cc) {
	    return(5);
	}

	abstract class Grid<T> extends RenderTree.Node.Track1 {
	    final Map<Coord, Pair<T, RenderTree.Slot>> cuts = new HashMap<>();
	    /* addon: moves whenever `cuts` does -- a cut in or out, a mesh swapped -- so what is derived from it can be
	     * kept until it moves (RecallTerrain.mergetick). */
	    int gen = 0;
	    final boolean position;
	    Loading lastload = new Loading("Initializing map...");

	    Grid(boolean position) {
		this.position = position;
	    }

	    Grid() {this(true);}

	    abstract T getcut(Coord cc);
	    RenderTree.Node produce(T cut) {return((RenderTree.Node)cut);}
	    /* addon: whether this grid is in the scene, which is when its tick does anything (RecallClick.tick). */
	    boolean inscene() {return(slot != null);}

	    void tick() {
		if(slot == null)
		    return;
		Loading curload = null;
		for(Coord cc : MapRaster.this.walk()) {   // addon: area, unless the raster holds a set of its own
		    Loading l = visit(cc);
		    if(l != null)
			curload = l;
		}
		this.lastload = curload;
		prune();
	    }

	    /* addon: the cuts put in, swapped or taken out since whoever reads this last emptied it -- null, and nothing
	     * kept, unless a raster that takes up what moved rather than walk every cut sets one (RecallTerrain). */
	    Set<Coord> changed = null;

	    private void moved(Coord cc) {
		gen++;   // addon: see gen
		if(changed != null)
		    changed.add(cc);
	    }

	    /* addon: one cut of tick()'s walk: put in, swapped for the mesh getcut answers now, or taken out where the
	     * raster skips it. The Loading that stopped it, or null. */
	    Loading visit(Coord cc) {
		if(MapRaster.this.skipcut(cc)) {   // rts: (F7)
		    Pair<T, RenderTree.Slot> cur = cuts.remove(cc);
		    if(cur != null) {
			cur.b.remove();
			moved(cc);
		    }
		    return(null);
		}
		try {
		    T cut = getcut(cc);
		    Pair<T, RenderTree.Slot> cur = cuts.get(cc);
		    if((cur == null) || (cur.a != cut)) {
			Coord2d pc = cc.mul(MCache.cutsz).mul(tilesz);
			RenderTree.Node draw = produce(cut);
			Pipe.Op cs = null;
			if(position)
			    cs = Location.xlate(new Coord3f((float)pc.x, -(float)pc.y, 0));
			RenderTree.Slot added;
			try {
			    added = slot.add(draw, cs);
			} catch(Loading l) {
			    /* addon: (terrain loading) the add compiles the cut's draw slot, and what stops it is a
			     * texture not yet prepared -- a small future queued behind every cut build. Urgent: the
			     * worker Defer keeps for this takes it, and the retry next frame goes through. */
			    l.boostprio(Defer.URGENT);
			    throw(l);
			}
			cuts.put(cc, new Pair<>(cut, added));
			moved(cc);
			if(cur != null)
			    cur.b.remove();
			if(MapRaster.this.liveground())
			    io.brodgar.addon.AddonManager.groundChanged();   // addon: 044.9 -- a cut's ground entered the scene
		    }
		} catch(Loading l) {
		    l.boostprio(MapRaster.this.loadprio(cc));   // addon: 5, unless the raster says otherwise
		    return(l);
		}
		return(null);
	    }

	    /* addon: the rest of tick(): every cut held that the raster no longer holds, out. */
	    void prune() {
		for(Iterator<Map.Entry<Coord, Pair<T, RenderTree.Slot>>> i = cuts.entrySet().iterator(); i.hasNext();) {
		    Map.Entry<Coord, Pair<T, RenderTree.Slot>> ent = i.next();
		    if(!MapRaster.this.holds(ent.getKey())) {   // addon: area.contains, unless as above
			ent.getValue().b.remove();
			i.remove();
			moved(ent.getKey());
			if(MapRaster.this.liveground())
			    io.brodgar.addon.AddonManager.groundChanged();   // addon: 044.9 -- ...and one left it
		    }
		}
	    }

	    /* addon: one cut as tick() would leave it, for a raster that knows which of its cuts moved: out if the raster
	     * no longer holds it, visited otherwise. */
	    Loading update(Coord cc) {
		if(!MapRaster.this.holds(cc)) {
		    Pair<T, RenderTree.Slot> cur = cuts.remove(cc);
		    if(cur != null) {
			cur.b.remove();
			moved(cc);
			if(MapRaster.this.liveground())
			    io.brodgar.addon.AddonManager.groundChanged();
		    }
		    return(null);
		}
		return(visit(cc));
	    }

	    public void removed(RenderTree.Slot slot) {
		super.removed(slot);
		if(changed != null)   // addon: see changed
		    changed.addAll(cuts.keySet());
		cuts.clear();
		gen++;   // addon: see gen
	    }
	}

	void tick() {
	    /* XXX: Should be taken out of the main rendering
	     * loop. Probably not a big deal, but still. */
	    try {
		Coord cc = new Coord2d(getcc()).floor(tilesz).div(MCache.cutsz);
		area = new Area(cc.sub(view, view), cc.add(view, view).add(1, 1));
		lastload = null;
	    } catch(Loading l) {
		l.boostprio(5);
		lastload = l;
	    }
	}

	public Loading loading() {
	    if(this.lastload != null)
		return(this.lastload);
	    return(null);
	}
    }

    public final Terrain terrain;
    public class Terrain extends MapRaster {
	/* addon: no culling of its own. It left the cuts out of the camera's view out of the TREE, and so
	 * out of the shadow pass too; frustum culling (frustumcull(), below) leaves them out of the main draw
	 * list only, so ground behind the camera still casts into view. */
	final Grid main = new Grid<MapMesh>() {
		MapMesh getcut(Coord cc) {
		    return(map.getcut(cc));
		}
	    };
	final Grid flavobjs = new Grid<RenderTree.Node>(false) {
		RenderTree.Node getcut(Coord cc) {
		    return(map.getfo(cc));
		}
	    };

	private Terrain() {
	}

	void tick() {
	    super.tick();
	    if(area != null) {
		main.tick();
		flavobjs.tick();
	    }
	}

	public void added(RenderTree.Slot slot) {
	    slot.add(main);
	    slot.add(flavobjs);
	    super.added(slot);
	}

	public Loading loading() {
	    Loading ret = super.loading();
	    if(ret != null)
		return(ret);
	    if((ret = main.lastload) != null)
		return(ret);
	    if((ret = flavobjs.lastload) != null)
		return(ret);
	    return(null);
	}
    }

    /* rts: (F7, specs/rts/plan.md) the merged view.
     *
     * Up to here the project rested on the characters being near enough that the anchor's own session
     * already saw all of them. Separate them and that stops being true -- the anchor streams neither
     * the ground under the others nor their gobs, so they simply vanish, and an RTS whose units
     * disappear when they spread out is not one.
     *
     * A member's surroundings are therefore rasterized into THIS scene, out of the member's own MCache
     * and OCache, under one translation: F1's offset, which is exactly what makes two login-relative
     * frames addressable in one space. The member is still never drawn as a view -- it has no camera
     * and no click-map. What is added here are nodes in the anchor's tree that happen to read another
     * session's data.
     *
     * Both halves yield to the anchor where the two worlds overlap: the same ground drawn twice is
     * z-fighting and the same tree drawn twice is a double tree, so the anchor wins every cut and every
     * gob it already has, and the member fills in only what is missing. */
    private class SessionTerrain extends MapRaster {
	final Glob mglob;
	final long mplgob;
	final Coord cutoff;   // member cut coords -> anchor cut coords: subtract
	SessionView fv;

	final Grid main = new Grid<MapMesh>() {
		MapMesh getcut(Coord cc) {
		    return(map.getcut(cc));
		}
	    };
	SessionTerrain(Glob mglob, long mplgob, Coord cutoff) {
	    super(mglob.map);
	    this.mglob = mglob;
	    this.mplgob = mplgob;
	    this.cutoff = cutoff;
	}

	void tick() {
	    /* Centred on the MEMBER's character, in the MEMBER's tile coords -- this raster reads that
	     * session's map, so it must be addressed in that session's frame. The translation on the
	     * slot above is what puts the result in the right place on screen. */
	    area = sessionarea(mglob, mplgob, this);
	    if(area != null)
		main.tick();
	}

	boolean skipcut(Coord cc) {
	    return(!fv.mine.contains(cc));
	}

	public void added(RenderTree.Slot slot) {
	    slot.add(main);
	    super.added(slot);
	}
    }

    private class SessionGobs extends Gobs {
	private final Coord2d fvoff;
	SessionView fv;

	SessionGobs(Glob mglob, Coord2d fvoff) {
	    super(mglob);
	    this.fvoff = fvoff;
	}

	/* One object, one copy -- the same rule the ground got, and it was missing here.
	 *
	 * Asking only the anchor was enough while there was one member. With two, both of them see the
	 * trees standing between them and both drew them: coincident geometry, z-fighting, and two
	 * Drawables animating out of phase, which is what "the trees are dancing" looks like.
	 *
	 * Ownership is positional rather than claimed: a gob belongs to the FIRST view, in a stable
	 * order, whose session can see it. That needs no shared set and no agreement about who ran
	 * first, which matters because this is called from Loader threads as well as from the tick --
	 * hence the immutable snapshot rather than the live map. */
	/* rts: a merged view claims nothing from anybody -- the anchor's own view is the only one whose
	 * gaining an object settles the question. Ownership between two merged views is positional and
	 * needs no eviction: skipgob answers it the same way on every thread. */
	void dedupe(Gob ob) {}

	boolean skipgob(Gob ob) {
	    if(glob.oc.getgob(ob.id) != null)
		return(true);
	    SessionView[] order = fvorder;
	    for(int i = 0; i < order.length; i++) {
		if(order[i] == fv)
		    return(false);
		if(order[i].mglob.oc.getgob(ob.id) != null)
		    return(true);
	    }
	    return(false);
	}

	/* A member's OCache holds everything the server has told it about -- every tree, bush and animal
	 * around it -- and none of that was being culled, only its ground was. Off-screen objects are as
	 * free to leave the scene as off-screen ground, and there are far more of them. */
	private boolean vis(Gob ob) {
	    try {
		return(gobvisible(ob.rc.sub(fvoff)));
	    } catch(RuntimeException e) {
		return(true);   /* if it cannot be placed, keep it rather than blink it out */
	    }
	}

	/* The dedupe boundary moves as the characters walk toward and away from each other, and neither
	 * OCache fires anything when it does -- a gob the anchor gains was never removed from the member.
	 * So the two sets are reconciled on a slow timer rather than per frame: the boundary moves at
	 * walking pace and this is a few hundred map lookups.
	 *
	 * addon: (117.2) that reconcile is Gobs.tick() now, and this is the whole of what a member's view
	 * adds to it -- its dedupe and its culling, asked in the one place the base asks whether it holds
	 * an object. The base could not keep a rule of its own here while this class ran a second pass on
	 * top: the two would disagree, and the merged view would draw the member's entire OCache, which is
	 * the cost the culling bought back. */
	boolean want(Gob ob) {
	    return(super.want(ob) && vis(ob));
	}
    }

    /* rts: (F7) the member's ground in the CLICK tree. Without this the merged terrain is scenery:
     * visible, and completely unclickable, because the pick pass tests against clmaptree alone -- which
     * is exactly why an order only landed while the anchor stood near the ground being clicked. */
    private class SessionClickMap extends ClickMap {
	final Glob mglob;
	final long mplgob;
	final Coord cutoff;
	SessionView fv;

	SessionClickMap(Glob mglob, long mplgob, Coord cutoff) {
	    super(mglob.map);
	    this.mglob = mglob;
	    this.mplgob = mplgob;
	    this.cutoff = cutoff;
	}

	void tick() {
	    area = sessionarea(mglob, mplgob, this);
	    if(area != null)
		grid.tick();
	}

	boolean skipcut(Coord cc) {
	    return(!fv.mine.contains(cc));
	}
    }

    /* rts: is any part of this cut on screen? The renderer does no frustum culling of its own --
     * States.Facecull is back-face, per triangle, and nothing in RenderList or DrawList tests
     * visibility -- so every node in the tree is submitted every frame whether or not it can be seen.
     * For the client's own terrain that hardly matters: it is a small square around the camera and
     * almost all of it is in view. A member's patch is somewhere else entirely and is routinely off
     * screen altogether, and paying full price for it is what makes a second character expensive.
     *
     * Conservative on purpose. The test is per-plane -- a cut is dropped only when all four corners
     * fall outside the SAME side of the frustum, never merely when none of them is inside, which is
     * the classic way to make a quad larger than the screen vanish. The corners are pushed outward by
     * a whole cut and the height range is generous, so ground rising into view at the edge is kept
     * rather than popped. Anything behind the camera has no meaningful projection at all, so a cut is
     * dropped for that only when every corner is behind it. */
    private boolean cutvisible(Coord anc) {
	Coord2d csz = new Coord2d(MCache.cutsz).mul(tilesz);
	Coord2d ul = new Coord2d(anc.mul(MCache.cutsz)).mul(tilesz).sub(csz);
	return(boxvisible(ul, ul.add(csz.mul(3))));
    }

    /** rts: the same test for a single object -- a couple of tiles across, tall enough for a tree. */
    private boolean gobvisible(Coord2d rc) {
	Coord2d m = tilesz.mul(3);
	return(boxvisible(rc.sub(m), rc.add(m)));
    }

    private boolean boxvisible(Coord2d ul, Coord2d br) {
	float zlo = -50, zhi = 100;
	try {
	    Coord3f cc = getcc();
	    zlo = cc.z - 100;
	    zhi = cc.z + 100;
	} catch(Loading e) {
	}
	return(boxvisible(ul, br, zlo, zhi));
    }

    /* addon: the same test over a height range of the caller's. */
    private boolean boxvisible(Coord2d ul, Coord2d br, float zlo, float zhi) {
	boolean left = true, right = true, down = true, up = true, behind = true;
	for(int i = 0; i < 8; i++) {
	    double x = ((i & 1) == 0) ? ul.x : br.x;
	    double y = ((i & 2) == 0) ? ul.y : br.y;
	    float z = ((i & 4) == 0) ? zlo : zhi;
	    HomoCoord4f h = clipxf(new Coord3f((float)x, (float)y, z), false);
	    if(h.w > 0)
		behind = false;
	    if(!(h.x < -h.w)) left = false;
	    if(!(h.x >  h.w)) right = false;
	    if(!(h.y < -h.w)) down = false;
	    if(!(h.y >  h.w)) up = false;
	}
	return(!(behind || left || right || up || down));
    }

    /* addon: the camera as the far ground asks it this tick: the scene's own projection and transform to the
     * camera, and the view's height in pixels. Null before the scene has a camera. */
    private io.brodgar.session.RecallLod.View recallview() {
	Pipe st = basic.state();
	haven.render.Camera cam = st.get(Homo3D.cam);
	Projection prj = st.get(Homo3D.prj);
	if((cam == null) || (prj == null))
	    return(null);
	Matrix4f mv = cam.fin(Matrix4f.id);
	Location.Chain loc = st.get(Homo3D.loc);
	if(loc != null)
	    mv = mv.mul(loc.fin(Matrix4f.id));
	return(new io.brodgar.session.RecallLod.View(prj.fin(Matrix4f.id), mv, sz.y));
    }

    /** rts: (F7) the cut rectangle around a member's character, in that member's own tile coords. */
    private Area sessionarea(Glob mglob, long mplgob, MapRaster raster) {
	try {
	    Gob pl = mglob.oc.getgob(mplgob);
	    if(pl == null)
		return(null);
	    Coord cc = new Coord2d(pl.getc()).floor(tilesz).div(MCache.cutsz);
	    raster.lastload = null;
	    /* One ring wider than the anchor draws of itself. The member already REQUESTS this much
	     * ground (the dormant branch of tick(), below), so the cuts are in its cache either way and
	     * this only meshes them -- and it is the cheapest cut of the gap between the two patches
	     * there is. Anything beyond it is ground nobody has asked the server for, and no rendering
	     * setting can draw ground the client does not have. */
	    int r = view + 1;
	    return(new Area(cc.sub(r, r), cc.add(r, r).add(1, 1)));
	} catch(Loading l) {
	    l.boostprio(5);
	    raster.lastload = l;
	    return(null);
	}
    }

    /** rts: (F7) one member's ground and objects, hanging in this scene under F1's offset. */
    private class SessionView {
	final Glob mglob;
	final long mplgob;
	final Coord2d off;
	final SessionTerrain fterrain;
	final SessionGobs fgobs;
	final SessionClickMap fclick;
	final RenderTree.Slot slot, clslot;
	final Coord cutoff;
	/* Which cuts THIS view is the one to draw, in its own cut coords. Recomputed each sessiontick and
	 * consulted by both of its rasters, so the terrain, the flavour layer and the click geometry
	 * always agree about what belongs to whom. */
	final Set<Coord> mine = new HashSet<>();

	SessionView(Glob mglob, long mplgob, Coord2d off) {
	    this.mglob = mglob;
	    this.mplgob = mplgob;
	    this.off = off;
	    Coord toff = Coord.of((int)Math.round(off.x / tilesz.x), (int)Math.round(off.y / tilesz.y));
	    this.cutoff = toff.div(MCache.cutsz);
	    this.fterrain = new SessionTerrain(mglob, mplgob, cutoff);
	    this.fgobs = new SessionGobs(mglob, off);
	    this.fclick = new SessionClickMap(mglob, mplgob, cutoff);
	    fterrain.fv = this;
	    fclick.fv = this;
	    fgobs.fv = this;
	    /* The scene negates y, so a world offset (ox, oy) is a scene offset (ox, -oy) -- and we are
	     * subtracting it, hence (-ox, +oy). One translation for the whole member: everything below
	     * it can go on speaking its own session's coordinates, which is exactly what it does.
	     *
	     * lockstate() is not optional. A slot whose state is locked -- and the render tree locks
	     * plenty of them: every map cut's click geometry, every composited gob -- may not depend on
	     * an ancestor whose state could still change, and it throws rather than risk a stale bake.
	     * Nothing above these two ever defined a Location before, so nothing was ever that ancestor;
	     * introducing one is what makes the declaration necessary. It is also simply true: the offset
	     * is fixed for this member, and a SessionView is rebuilt whole if it ever changes. */
	    /* ShadowMap.maskshadow keeps this whole patch out of the shadow pass, which is a second full
	     * render of every triangle in it. The shadow map is a 750-unit box around the ANCHOR's
	     * character, so a patch far enough away to need merging at all contributes nothing to it and
	     * is being rasterized for no pixels; and when the two characters are close enough for it to
	     * matter, the anchor has claimed that ground and this patch is drawing almost none of it. It
	     * still receives shadows -- only casting into the map is given up. */
	    Pipe.Op xl = Pipe.Op.compose(Location.xlate(new Coord3f((float)-off.x, (float)off.y, 0)),
					 ShadowMap.maskshadow);
	    this.slot = basic.add((RenderTree.Node)null, xl);
	    slot.lockstate();
	    slot.add(fterrain);
	    slot.add(fgobs);
	    this.clslot = clmaptree.add((RenderTree.Node)null, xl);
	    clslot.lockstate();
	    clslot.add(fclick);
	}

	void tick(Set<Coord> claimed) {
	    mine.clear();
	    Area a = sessionarea(mglob, mplgob, fterrain);
	    if(a != null) {
		for(Coord cc : a) {
		    Coord anc = cc.sub(cutoff);
		    /* First claim wins, and the anchor's own ground is claimed before any of this runs.
		     * Two sessions standing together see the SAME ground and the same objects; drawing
		     * it once per session is not a merge, it is the same picture stacked on itself --
		     * z-fighting, doubled trees and twice the geometry for no pixels gained. */
		    if(!claimed.add(anc))
			continue;
		    if(!cutvisible(anc))
			continue;
		    mine.add(cc);
		}
	    }
	    fterrain.tick();
	    fgobs.tick();
	    fclick.tick();
	}

	/* rts: a rendered gob needs gtick() EVERY frame -- that is what uploads its animated pose, and
	 * a Drawable whose pose is never refreshed is drawn from whatever happened to be in its buffers,
	 * which is why merged trees jittered in position and height. Glob.gtick was deliberately not
	 * called for member sessions in F0, and that was right then: nothing of theirs was in a render
	 * tree. The merged view made it wrong and nothing said so.
	 *
	 * Only the gobs this view actually put in the scene, not the member's whole OCache -- the culled
	 * ones have no pose to upload and iterating them all would undo the culling's saving. */
	void gtick(Render out) {
	    List<Gob> obs;
	    synchronized(fgobs) {
		obs = new ArrayList<>(fgobs.current.keySet());
	    }
	    for(Gob ob : obs) {
		try {
		    synchronized(ob) {
			ob.gtick(out);
		    }
		} catch(RuntimeException e) {
		    /* one gob's failure is not the frame's */
		}
	    }
	}

	void remove() {
	    slot.remove();
	    clslot.remove();
	}
    }

    private final Map<String, SessionView> sessionviews = new LinkedHashMap<>();
    /* An immutable snapshot of sessionviews in a stable order, safe to walk from a Loader thread. */
    private volatile SessionView[] fvorder = new SessionView[0];
    private double lastreq = 0, lastsession = 0;

    /* 068: the remembered ground's source -- an MCache of its own, filled out of the map database.
     * Built on the first tick that has a minimap to take sessloc from; RecallTerrain below is what
     * draws it, and :recall is what reports it. */
    private io.brodgar.session.Recall recall = null;
    private RecallTerrain recallterrain = null;
    private RenderTree.Slot s_recall = null;
    /* addon: the view distance's far ground: zoom grids, each at the detail its size on screen calls for.
     * It decides which grids the full-detail raster draws, too. */
    private io.brodgar.session.RecallLod recalllod = null;
    private RenderTree.Slot s_lod = null;
    /* addon: and both in the click pass, so a click on recorded ground -- near or far -- is a click on
     * the ground like any other: the full-detail cuts the recorded raster has in the scene, and the far
     * cells the rings have in theirs. */
    private RecallClick recallclick = null;
    private RenderTree.Slot s_recallclick = null, s_lodclick = null;

    private class RecallClick extends MapRaster {
	final Grid<MapMesh> grid = new Grid<MapMesh>() {
		MapMesh getcut(Coord cc) {
		    return(map.getcut(cc));
		}
		RenderTree.Node produce(MapMesh cut) {
		    return(new MapClick(cut).apply(cut.flat));
		}
	    };

	RecallClick(MCache map) {
	    super(map);
	}

	/* Exactly the cuts the drawn raster has in the scene: nothing clickable that is not seen. */
	boolean skipcut(Coord cc) {
	    RecallTerrain t = recallterrain;
	    /* addon: and only of a grid drawn: one held while the far ground stands in for it is clicked there;
	     * nor a cut held under the live ground, which the live click map answers for. */
	    return((t == null) || !t.main.cuts.containsKey(cc) || !t.shown.contains(cc.div(MCache.cutn)) ||
		   terrain.main.cuts.containsKey(cc));
	}

	/* addon: the drawn raster's own cuts, and not the rectangle around them (MapRaster.walk). */
	Iterable<Coord> walk() {
	    return(recallterrain.main.cuts.keySet());
	}

	boolean holds(Coord cc) {
	    return(recallterrain.main.cuts.containsKey(cc));
	}

	boolean liveground() {
	    return(false);
	}

	void tick() {
	    RecallTerrain t = recallterrain;
	    area = (t == null) ? null : t.area;
	    /* addon: nothing moved under the drawn raster's cuts this tick (RecallTerrain.idle), and nothing of
	     * this one's own still to come: nothing to do. */
	    if((t != null) && t.idle && (grid.lastload == null) && t.clickdirty.isEmpty())
		return;
	    /* addon: nor when nothing this walk reads has moved since it last ran: the drawn raster's cuts, the live
	     * raster's and its own (MapRaster.Grid.gen of each) and the grids drawn whole -- a camera panning over ground held
	     * whole, which is a walk of every cut held spared every tick. */
	    boolean same = (t != null) && grid.inscene() && (grid.lastload == null) && (grid.gen == cmygen) &&
		(terrain.main.gen == clgen) && t.shown.equals(cshown);
	    if(same && (t.main.gen == cgen) && t.clickdirty.isEmpty())
		return;
	    if(area != null) {
		if(same) {
		    /* addon: only the drawn raster's cuts moved (RecallTerrain.drain): those are what this walk would find
		     * moved, and the rest is where the last walk left it. As the frame's uploads let it
		     * (io.brodgar.perf.UploadBudget): what does not fit is taken up by the next tick. A cut's click mesh
		     * is about CLICKBYTES. */
		    Loading last = null;
		    for(Iterator<Coord> i = t.clickdirty.iterator(); i.hasNext();) {
			if(!io.brodgar.perf.UploadBudget.room(true))
			    break;
			Coord cc = i.next();
			i.remove();
			int g0 = grid.gen;
			Loading l = grid.update(cc);
			if(l != null)
			    last = l;
			if(grid.gen != g0)
			    io.brodgar.perf.UploadBudget.spend(true, CLICKBYTES);
		    }
		    grid.lastload = last;
		} else {
		    grid.tick();
		    t.clickdirty.clear();
		}
		if((t != null) && grid.inscene()) {
		    cmygen = grid.gen;
		    cgen = t.main.gen;
		    clgen = terrain.main.gen;
		    cshown = t.shown;
		}
	    }
	}
	private int cgen = -1, clgen = -1, cmygen = -1;
	private Set<Coord> cshown = null;
	private static final long CLICKBYTES = 48 * 1024;

	public void added(RenderTree.Slot slot) {
	    slot.add(grid);
	    super.added(slot);
	}
    }

    /* 068.2: the remembered ground, in the scene.
     *
     * The client's own Terrain centres its area on getcc() -- the player's own cut -- so a camera panned
     * off the character arrives at a void, and widening THAT raster is not the fix: every cut outside the
     * streamed set calls MCache.getgrid, which asks the server for ground the character is nowhere near.
     * This is the same machinery pointed at the source filled from the map database instead, which has
     * that ground already and no wire to ask down.
     *
     * Three things make it a second raster rather than a second copy of the first.
     *
     * What it holds is decided by where the CAMERA is and where the character is -- the grids the far
     * ground (RecallLod) hands over -- and it is bounded by what the source has actually read: Recall fills
     * those grids and one grid more around them, and this draws none of that margin. It is the fill
     * MapMesh.dotrans needs -- the transition pass reads one tile across the cut edge, so a cut with no
     * neighbour grid throws LoadingMap and never completes. Drawing to the edge of the fill would leave a
     * permanent ring of Loading cuts, each of them putting its absent neighbour into a request queue
     * nothing may ever send.
     *
     * It yields every cut the live Terrain claims. The two sources hold the SAME ground wherever they
     * overlap -- same tiles, same heights, straight off the same server -- so drawing both is not a merge
     * but one mesh laid on its twin, which is z-fighting. The live one wins, exactly as the anchor wins
     * over a member's patch, and the join has no step in it because the height either side came from
     * the same record.
     *
     * addon: it yields a cut only while the live Terrain has that cut IN THE SCENE, and it builds and holds
     * the cuts it yields all the same. The live area moves a cut at a time as the character walks, and drops
     * a cut the moment it leaves: a raster that yields the whole area and builds none of it left a hole on
     * both edges of every step -- the cut the live side had not drawn yet, and the cut it had just let go,
     * which took a build to come back -- and the scene showed the sky through it for a few frames. Holding
     * both, each side takes a cut up or gives it back in the very tick the other lets it go (mergetick).
     *
     * addon: every grid it is handed is built, on screen or not, and frustum culling leaves out of the draw
     * what the camera cannot see; this ground is masked out of the shadow pass at its slot regardless (the
     * shadow box is 750 units around the character), so there is no shadow drawn for any of it. A grid held
     * out of view is one a turning camera finds built. */
    /* 068.4: the cut cap. The grids held whole are the ones the far ground (RecallLod) hands over -- the
     * few close enough to the camera's eye that anything coarser would show, the ones within reach of the
     * live ground, and the ones still drawn whole while what replaces them is built -- so what is wanted is
     * bounded by the screen, by the live area and by the heap (RecallLod.wholecap), and the far ground draws the
     * rest. A grid is drawn whole only with every cut it can build, so
     * the cap is all of them: what bounds the cost is how many grids that is, and the build budget below
     * bounds how fast they fill. */
    private static int recallcutcap(int ngrids) {
	return(ngrids * MCache.cutn.x * MCache.cutn.y);
    }

    /* 120.3: and how many cut meshes this may have IN FLIGHT, which is a concurrency target and not a
     * quota per tick. A cut still building is not in `cuts` yet, so what this counts is what has been
     * started and not yet arrived; the raster ticks every ctick, so a build that finishes is replaced
     * within a frame rather than within a fifth of a second, and the throughput of the whole feature is
     * this number over the build's own latency rather than this number over a period.
     *
     * So the number to state is a share of the machine. addon: a quarter of its logical cores (Defer.maxthreads
     * is max(2, cores - 1)), at least one. A cut is a few milliseconds of arithmetic over arrays that do not
     * fit a core's cache, and cuts built side by side slow one another down as much as they add: the cut the
     * screen waits for at login cost 47 ms built alone and 300-400 built beside thirteen others on sixteen
     * logical cores (Defer.take). The pool's other users -- the live terrain's own cuts, every resource, the
     * far ground's cells, this feature's own disk reads (Recall.maxread) -- and the frame's own threads are
     * what the rest of the machine is left for; the ground the view is not showing waits behind all of them
     * (RecallTerrain.loadprio). */
    private static final int recallmaxbuild = Math.max(1, (Defer.maxthreads + 1) / 4);

    private class RecallTerrain extends MapRaster {
	/* Which cuts this raster is to hold, computed once per tick: read back from the record, buildable,
	 * and within both budgets. Nearest-first, so a pan grows the drawn ground outward from where the camera
	 * is looking rather than in grid order -- and ordered, since that is the order Grid.tick asks for their
	 * builds (walk). */
	final Set<Coord> draw = new LinkedHashSet<>();
	/* 120.2: which GRIDS this raster wants, which is what the source reads. Replaced whole rather
	 * than mutated, because Recall's sweep reads it from a Defer thread while this is written from
	 * the UI thread -- the same rule Recall.Base already obeys. */
	Set<Coord> wantgrids = Collections.emptySet();
	/* Which grids to hold at full detail, in session grid coords: the far ground's answer, handed over
	 * every tick (RecallLod.detail). */
	Set<Coord> grids = Collections.emptySet();
	/* addon: of those, the ones drawn this tick (RecallLod.shown). One not among them is built and merged
	 * all the same, out of the scene, while the far ground stands in for it: what lets it be swapped in
	 * with nothing missing once it is whole (ready). */
	Set<Coord> shown = Collections.emptySet();
	/* addon: and the grids the view wants whole this tick, drawn yet or not (RecallLod.onscreen): built and merged
	 * first, and the rest -- held for a turn of the camera or for the live ground to walk into -- after
	 * everything else that is loading (loadprio). */
	Set<Coord> onscreen = Collections.emptySet();
	/* addon: moves whenever what ready() answers may have. */
	int mergegen = 0;
	/* addon: how many cuts each held grid has that can be built, which a grid is whole with; and the grids
	 * whole this tick: every such cut held, and the merged copy of the ones the live raster is not drawing
	 * made (mergetick). */
	private Map<Coord, Integer> expect = Collections.emptyMap();
	private Set<Coord> whole = Collections.emptySet();
	/* addon: the cuts the live raster had in the scene last tick, which this one did not draw. */
	private Set<Coord> lastlive = Collections.emptySet();
	Coord2d center = null;
	/* addon: the candidates the last whole tick made (every cut of a grid handed over that the source holds and
	 * can build), and what they were made from: the grids handed over and the source's chseq. */
	private List<Coord> cand = Collections.emptyList();
	private Set<Coord> cgrids = null;
	private int cchseq = -1;
	/* addon: what the last whole tick was made from, and whether it left anything to do. A tick that finds all
	 * of it where it was, nothing it asked for still to come and no mesh built since, has nothing to do, and
	 * does nothing: every tick of a camera standing or turning, over grids held whole all around it. A mesh
	 * built -- a rebuild of an invalidated cut, which goes on answering its old mesh until it lands -- is
	 * taken up by the whole ticks that follow it for IDLEWAIT. `idle` says the last tick did nothing, for the
	 * click raster that walks the same cuts (RecallClick). */
	private static final double IDLEWAIT = 0.5;
	private Set<Coord> tgrids = null, tshown = null, tlive = null;
	private int tchseq = -1, tgen = -1, tbuilt = -1;
	private double tbuiltat = 0;
	private boolean settled = false;
	boolean idle = false;

	/* Typed rather than raw, unlike Terrain's beside it: 120.4 reads `cuts` by key, and a raw Grid
	 * hands back a raw Map whose keys are Objects.
	 *
	 * addon: it still holds every cut this raster has in the scene -- what the source may not drop,
	 * what is clickable, what the budgets count -- but a cut's slot draws nothing: the ground is drawn
	 * a GRID at a time by `merged` below. */
	final Grid<MapMesh> main = new Grid<MapMesh>() {
		{changed = new HashSet<>();}   // addon: see drain
		MapMesh getcut(Coord cc) {
		    return(map.getcut(cc));
		}
		RenderTree.Node produce(MapMesh cut) {
		    return(RenderTree.Node.nil);
		}
	    };
	RecallTerrain(MCache map) {
	    super(map);
	    map.builtlog = new java.util.concurrent.ConcurrentLinkedQueue<>();   // addon: see maintick
	}

	/* addon: THE GROUND IS DRAWN A GRID AT A TIME. A cut's meshes are a draw call each -- one per
	 * material it holds, a few hundred triangles apiece -- and hundreds of cuts on screen made them most
	 * of the scene's draw calls. Each grid with cuts in `main` is drawn instead as the concatenation of
	 * those cuts' meshes -- all but the ones the live raster has in the scene -- one per material
	 * (io.brodgar.session.GroundMerge), made again whenever the set of its cuts changes: at once when every
	 * cut the grid is to hold has arrived, otherwise once the set has stood still for MERGEWAIT, so a grid
	 * still building is not copied again for every cut that lands. At most MERGES grids are made per tick;
	 * one waiting keeps drawing its previous version, which owns its buffers and holds on to the cuts it came from. A
	 * grid the live raster has just taken a cut of, or given one back, is made at once and past that
	 * budget (mergetick). Frustum culling then tests the grid as one box. */
	private static final int MERGES = 4;
	private static final double MERGEWAIT = 0.5;
	private final class Merged {
	    final Map<Coord, MapMesh> src;
	    final io.brodgar.session.GroundMerge.Node node;
	    RenderTree.Slot slot = null;

	    Merged(Map<Coord, MapMesh> src, io.brodgar.session.GroundMerge.Node node) {
		this.src = src;
		this.node = node;
	    }

	    void drop() {
		if(slot != null) {
		    slot.remove();
		    slot = null;
		}
		node.dispose();
	    }
	}
	final Map<Coord, Merged> merged = new HashMap<>();
	long nmerges = 0;   // grids made since the raster was, for `instcensus`
	/* addon: the merged grids of grids this raster no longer holds, out of the scene and still on the GPU, least
	 * recently parked first: a zoom in drops a few hundred grids out of what is drawn whole and a zoom back out wants
	 * them again, and one whose cuts are the very meshes it was made from is put back as it is, with nothing to merge
	 * or upload. Up to PARKCAP bytes of them; past that, the oldest go. */
	private static final long PARKCAP = 256L << 20;
	private final Map<Coord, Merged> parked = new LinkedHashMap<>();
	private long parkbytes = 0;

	private void park(Coord g, Merged m) {
	    if(m.slot != null) {
		m.slot.remove();
		m.slot = null;
	    }
	    Merged old = parked.remove(g);
	    if(old != null) {
		parkbytes -= old.node.bytes;
		old.node.dispose();
	    }
	    parked.put(g, m);
	    parkbytes += m.node.bytes;
	    for(Iterator<Merged> i = parked.values().iterator(); i.hasNext() && (parkbytes > PARKCAP);) {
		Merged d = i.next();
		i.remove();
		parkbytes -= d.node.bytes;
		d.node.dispose();
	    }
	}

	/* addon: the grid's parked merge if it was made from exactly these cuts, taken out of `parked`; null otherwise,
	 * and a parked one made from others disposed. */
	private Merged unpark(Coord g, Map<Coord, MapMesh> cur) {
	    Merged m = parked.remove(g);
	    if(m == null)
		return(null);
	    parkbytes -= m.node.bytes;
	    if(samecuts(m.src, cur))
		return(m);
	    m.node.dispose();
	    return(null);
	}
	private final Map<Coord, Merged> pending = new HashMap<>();
	private final Map<Coord, Double> unsettled = new HashMap<>();

	private boolean samecuts(Map<Coord, MapMesh> a, Map<Coord, MapMesh> b) {
	    if(a.size() != b.size())
		return(false);
	    for(Map.Entry<Coord, MapMesh> e : a.entrySet()) {
		if(b.get(e.getKey()) != e.getValue())
		    return(false);
	    }
	    return(true);
	}

	/* addon: what mergetick derives from `main.cuts` and the live cuts, per grid: every cut of it held, and of those the
	 * ones the live raster is not drawing. Kept a grid at a time -- the grids that moved (`mdirty`) -- and never made
	 * again from every cut held: a ground filling in moves a cut or two a frame out of thousands held. */
	private final Map<Coord, Map<Coord, MapMesh>> have = new HashMap<>(), mine = new HashMap<>();
	/* addon: the grids mergetick is to look at again: a cut of it moved (drain), the live raster's share of it moved, it
	 * came into what is drawn whole or left it, what it is to hold moved (setexpect), or a cut of it was let in. */
	private final Set<Coord> mdirty = new HashSet<>();
	/* addon: how many cuts of each grid are let in (`draw`), kept as they are let in. */
	private final Map<Coord, Integer> want = new HashMap<>();
	private Set<Coord> mshown = Collections.emptySet();

	/* addon: `live` is the cuts the live raster has in the scene this tick. */
	private void mergetick(Set<Coord> live) {
	    if(slot == null)
		return;
	    /* addon: the grids whose share the live raster has just changed. Each is made again in this very
	     * tick, past MERGEWAIT and past the budget: the frame that sees a cut join the live ground or leave
	     * it must see this raster give that cut up or take it over, or the cut is drawn twice or not at all.
	     * The live raster ticks first (MapView.tick), so both land in one frame. A step across a cut
	     * boundary moves a row of five cuts on each side of the live area: two grids a side at most. */
	    Set<Coord> handover = new HashSet<>();
	    for(Coord cc : live) {
		if(!lastlive.contains(cc))
		    handover.add(cc.div(MCache.cutn));
	    }
	    for(Coord cc : lastlive) {
		if(!live.contains(cc))
		    handover.add(cc.div(MCache.cutn));
	    }
	    lastlive = live;
	    mdirty.addAll(handover);
	    /* addon: and the grids drawn whole this tick and not the last, or the other way round: one the far ground stands
	     * in for is made whole or not at all, and one drawn is made with what it has. */
	    Set<Coord> shown = this.shown;
	    if(!shown.equals(mshown)) {
		for(Coord g : shown) {
		    if(!mshown.contains(g))
			mdirty.add(g);
		}
		for(Coord g : mshown) {
		    if(!shown.contains(g))
			mdirty.add(g);
		}
		mshown = new HashSet<>(shown);
	    }
	    if(!mdirty.isEmpty() || !pending.isEmpty() || !unsettled.isEmpty())
		mergepass(handover, shown);
	    /* addon: into the scene what is drawn whole this tick, and out of it what is not. One made while it is
	     * not drawn went in above all the same -- that add is what prepares its materials, and throws while
	     * one is not ready -- and comes out here, before any frame is drawn with it, to go back in with
	     * nothing left to wait for the tick it is. */
	    for(Map.Entry<Coord, Merged> e : merged.entrySet()) {
		Merged m = e.getValue();
		boolean show = shown.contains(e.getKey());
		if(show && (m.slot == null)) {
		    Coord2d gp = e.getKey().mul(MCache.cmaps).mul(tilesz);
		    try {
			m.slot = slot.add(m.node, Location.xlate(new Coord3f((float)gp.x, -(float)gp.y, 0)));
		    } catch(Loading l) {
			l.boostprio(Defer.URGENT);
		    }
		} else if(!show && (m.slot != null)) {
		    m.slot.remove();
		    m.slot = null;
		}
	    }
	}

	/* addon: mergetick's own pass, over the grids that moved and the ones still waiting: each made again where its cuts
	 * moved. `handover` is the grids whose share the live raster has just changed, `shown` the grids drawn whole this
	 * tick. */
	private void mergepass(Set<Coord> handover, Set<Coord> shown) {
	    Set<Coord> todo = new HashSet<>(mdirty);
	    todo.addAll(pending.keySet());
	    todo.addAll(unsettled.keySet());
	    mdirty.clear();
	    Set<Coord> live = lastlive;
	    for(Coord g : todo) {
		Map<Coord, MapMesh> h = null, m = null;
		Coord ul = g.mul(MCache.cutn);
		for(int cy = 0; cy < MCache.cutn.y; cy++) {
		    for(int cx = 0; cx < MCache.cutn.x; cx++) {
			Coord cc = ul.add(cx, cy);
			Pair<MapMesh, RenderTree.Slot> c = main.cuts.get(cc);
			if(c == null)
			    continue;
			if(h == null)
			    h = new HashMap<>();
			h.put(cc, c.a);
			if(!live.contains(cc)) {
			    if(m == null)
				m = new HashMap<>();
			    m.put(cc, c.a);
			}
		    }
		}
		if(h == null)
		    have.remove(g);
		else
		    have.put(g, h);
		if(m == null) {
		    mine.remove(g);
		    Merged d = merged.remove(g);
		    if(d != null) {
			park(g, d);
			mergegen++;
		    }
		    Merged p = pending.remove(g);
		    if(p != null)
			p.drop();
		    unsettled.remove(g);
		} else {
		    mine.put(g, m);
		    Merged p = pending.get(g);
		    if((p != null) && !samecuts(p.src, m)) {
			p.drop();
			pending.remove(g);
		    }
		}
	    }
	    double now = Utils.rtime();
	    int budget = MERGES;
	    /* addon: the grids the view wants whole first, so the budget of MERGES goes to the ground on screen. */
	    final Set<Coord> vis = this.onscreen;
	    List<Coord> order = new ArrayList<>(todo.size());
	    for(Coord g : todo) {
		if(mine.containsKey(g))
		    order.add(g);
	    }
	    order.sort((a, b) -> Boolean.compare(!vis.contains(a), !vis.contains(b)));
	    for(Coord g : order) {
		Map<Coord, MapMesh> cur = mine.get(g);
		int nheld = have.get(g).size();
		Merged m = merged.get(g);
		if((m != null) && samecuts(m.src, cur)) {
		    unsettled.remove(g);
		    continue;
		}
		if((m == null) && !pending.containsKey(g)) {
		    /* addon: made from these very cuts before, and parked: back as it is (park). Into the scene, if it is
		     * drawn, below. */
		    Merged pk = unpark(g, cur);
		    if(pk != null) {
			merged.put(g, pk);
			mergegen++;
			unsettled.remove(g);
			continue;
		    }
		}
		Merged p = pending.get(g);
		if(p == null) {
		    /* addon: one the far ground stands in for is made whole or not at all: nothing is to see a
		     * part of it, and a part would only be made again for every cut that lands. */
		    if(!shown.contains(g) && (nheld < expect.getOrDefault(g, Integer.MAX_VALUE))) {
			unsettled.remove(g);
			continue;
		    }
		    Double since = unsettled.get(g);
		    if(since == null)
			unsettled.put(g, since = now);
		    if(!handover.contains(g)) {
			boolean complete = nheld >= want.getOrDefault(g, 0);
			if(!complete && ((now - since) < MERGEWAIT))
			    continue;
			/* addon: and as the frame's uploads let it (io.brodgar.perf.UploadBudget), from the view's pool for a
			 * grid the view wants whole: one that waits is made in a later tick, where it is in the order. Not
			 * one already drawn whole, which with no merge is a hole. */
			if((budget <= 0) || (!shown.contains(g) && !io.brodgar.perf.UploadBudget.room(vis.contains(g))))
			    continue;
			budget--;
		    }
		    Coord gul = g.mul(MCache.cutn);
		    List<io.brodgar.session.GroundMerge.Cut> cuts = new ArrayList<>(cur.size());
		    for(Map.Entry<Coord, MapMesh> ce : cur.entrySet()) {
			Coord d = ce.getKey().sub(gul).mul(MCache.cutsz);
			cuts.add(new io.brodgar.session.GroundMerge.Cut(ce.getValue(), (float)(d.x * tilesz.x), -(float)(d.y * tilesz.y)));
		    }
		    p = new Merged(new HashMap<>(cur), io.brodgar.session.GroundMerge.merge(cuts));
		    io.brodgar.perf.UploadBudget.spend(vis.contains(g) || shown.contains(g), p.node.bytes);   // addon: what its add below uploads
		}
		Coord2d gp = g.mul(MCache.cmaps).mul(tilesz);
		try {
		    p.slot = slot.add(p.node, Location.xlate(new Coord3f((float)gp.x, -(float)gp.y, 0)));
		} catch(Loading l) {
		    /* A material's texture not prepared yet: the copy waits, and the add is tried again next
		     * tick without making it anew. */
		    l.boostprio(Defer.URGENT);
		    pending.put(g, p);
		    continue;
		}
		pending.remove(g);
		if(m != null)
		    m.drop();
		nmerges++;
		merged.put(g, p);
		mergegen++;
		unsettled.remove(g);
	    }
	    wholepass(todo);
	}

	/* addon: and which of the grids looked at are whole now: every cut of it that can be built held, and the merged mesh
	 * of the ones the live raster is not drawing made -- or none left for this raster to draw. */
	private void wholepass(Set<Coord> todo) {
	    Set<Coord> wh = null;
	    for(Coord g : todo) {
		boolean is = false;
		Integer e = expect.get(g);
		if(e != null) {
		    Map<Coord, MapMesh> h = have.get(g);
		    if((h != null) && (h.size() >= e)) {
			Map<Coord, MapMesh> cur = mine.get(g);
			Merged m = merged.get(g);
			is = (cur == null) || ((m != null) && samecuts(m.src, cur));
		    }
		}
		if(is != whole.contains(g)) {
		    if(wh == null)
			wh = new HashSet<>(whole);
		    if(is)
			wh.add(g);
		    else
			wh.remove(g);
		}
	    }
	    if(wh != null) {
		whole = wh;
		mergegen++;
	    }
	}

	/* addon: whether this grid can be drawn whole now (session grid coords): whole (mergetick), or drawn
	 * already, which a copy of it goes on being. What the far ground swaps it in on, and until then stands
	 * in for. */
	boolean ready(Coord g) {
	    return(whole.contains(g) || shown.contains(g));
	}

	/* addon: the cuts of this raster the scene shows: of the grids drawn, every cut held that the live
	 * raster is not drawing. What `recallCutsDrawn` counts. */
	int ndrawn() {
	    int n = 0;
	    Set<Coord> shown = this.shown;
	    for(Coord cc : main.cuts.keySet()) {
		if(shown.contains(cc.div(MCache.cutn)) && !lastlive.contains(cc))
		    n++;
	    }
	    return(n);
	}

	/* addon: how many draw calls the merged ground is, and how many cut meshes went into it. */
	int mergeddrawn() {
	    int n = 0;
	    for(Merged m : merged.values())
		n += m.node.ndrawn;
	    return(n);
	}
	int mergedsource() {
	    int n = 0;
	    for(Merged m : merged.values())
		n += m.node.nsource;
	    return(n);
	}

	public void removed(RenderTree.Slot slot) {
	    /* The merged grids' slots went out with this one; what they built is disposed here. */
	    for(Merged m : merged.values()) {
		m.slot = null;
		m.node.dispose();
	    }
	    merged.clear();
	    for(Merged m : pending.values())
		m.node.dispose();
	    pending.clear();
	    for(Merged m : parked.values())
		m.node.dispose();
	    parked.clear();
	    parkbytes = 0;
	    unsettled.clear();
	    /* addon: and nothing is whole any more, nor drawn: what the far ground asks before this raster ticks again
	     * (ready), which would otherwise stop standing in for grids this raster no longer has a mesh of. */
	    whole = Collections.emptySet();
	    shown = Collections.emptySet();
	    lastlive = Collections.emptySet();
	    have.clear();
	    mine.clear();
	    mshown = Collections.emptySet();
	    mergegen++;
	    settled = false;   // addon: and its next tick is a whole one
	    mainfull = true;
	    super.removed(slot);
	}

	/* addon: the drawn raster's own cuts, and not the rectangle around them (MapRaster.walk): what it holds
	 * is the grids around the character and the grids around where the camera looks. */
	Iterable<Coord> walk() {
	    return(draw);
	}

	boolean holds(Coord cc) {
	    return(draw.contains(cc));
	}

	/* addon: the candidates by grid -- every cut of a grid handed over that the source holds and can build -- the grids
	 * in the order they are let in, nearest the camera's cut first, and how far into each grid's own list, nearest
	 * first, the cuts let in reach. */
	private Map<Coord, List<Coord>> gcuts = Collections.emptyMap();
	private List<Coord> gorder = Collections.emptyList();
	private final Map<Coord, Integer> gnext = new HashMap<>();
	/* addon: the cuts let in whose mesh is not built yet, which the build budget counts; the ones whose last visit met a
	 * Loading, visited again every tick until one does not; and the ones whose mesh has just been built (MCache.builtlog),
	 * visited until it is taken up. What a walk of every cut let in found, every tick a cut was on its way. */
	private final Set<Coord> flying = new LinkedHashSet<>(), retry = new LinkedHashSet<>(), watch = new HashSet<>();
	/* addon: whether the next tick visits every cut let in -- one was let go, the raster came into the scene, or the
	 * source or the ground settings moved (a grid filled again, or a setting moved, invalidates a cut only as getcut
	 * asks for it) -- and what the last one that did was made with. */
	private boolean mainfull = true;
	private int mtchseq = -1, mtgen = -1;
	/* addon: the cuts of `main` that moved since RecallClick last took them up (drain). */
	final Set<Coord> clickdirty = new HashSet<>();

	void tick() {
	    Coord2d c = this.center;
	    Set<Coord> grids = this.grids;
	    /* addon: the cuts the live raster has in the scene this tick -- it ticked first -- which this one holds
	     * and does not draw. */
	    Set<Coord> live = new HashSet<>();
	    for(Object cc : terrain.main.cuts.keySet())
		live.add((Coord)cc);
	    /* addon: nothing to do (`settled`). The centre only orders what is still to be built, and a settled
	     * tick has none. */
	    int chseq = map.chseq, gen = io.brodgar.perf.Performance.groundGeneration(), built = map.meshbuilt;
	    double now = Utils.rtime();
	    if(built != tbuilt) {
		tbuilt = built;
		tbuiltat = now;
	    }
	    if(settled && (chseq == tchseq) && (gen == tgen) && ((now - tbuiltat) > IDLEWAIT) && grids.equals(tgrids) &&
	       shown.equals(tshown) && live.equals(tlive)) {
		idle = true;
		return;
	    }
	    idle = false;
	    tgrids = grids;
	    tshown = shown;
	    tlive = live;
	    tchseq = chseq;
	    tgen = gen;
	    if((c == null) || grids.isEmpty()) {
		/* addon: nothing to hold whole -- a camera high over the map draws all of it as far ground -- and
		 * what was held goes all the same: an empty area takes every cut out, and every merged grid with
		 * them. Out of the scene, both ticks below return at once. */
		area = new Area(Coord.z, Coord.z);
		draw.clear();
		flying.clear();
		retry.clear();
		watch.clear();
		gnext.clear();
		for(Coord g : want.keySet())
		    mdirty.add(g);
		want.clear();
		gcuts = Collections.emptyMap();
		gorder = Collections.emptyList();
		cand = Collections.emptyList();
		cgrids = null;
		wantgrids = Collections.emptySet();
		setexpect(Collections.emptyMap());
		mainfull = true;
		maintick(chseq, gen, Collections.emptyList());
		drain();
		mergetick(live);
		settled = settle(0);
		return;
	    }
	    /* addon: the candidates -- every cut of a grid handed over that the source holds and that can be built --
	     * made again only when the grids handed over or the ones the source holds (chseq) have moved. A camera
	     * panning over grids held whole moves neither, tick after tick. */
	    boolean candnew = !grids.equals(cgrids) || (chseq != cchseq);
	    if(candnew) {
		/* In grids rather than in cuts, because grids are the unit the source reads and the margin is
		 * a grid wide. cutn is cmaps/cutsz, so a grid coord scales to the cut coord of its corner. */
		Coord glo = null, ghi = null;
		for(Coord g : grids) {
		    glo = (glo == null) ? g : Coord.of(Math.min(glo.x, g.x), Math.min(glo.y, g.y));
		    ghi = (ghi == null) ? g : Coord.of(Math.max(ghi.x, g.x), Math.max(ghi.y, g.y));
		}
		area = new Area(glo.mul(MCache.cutn), ghi.add(1, 1).mul(MCache.cutn));
		/* 120.2: and what the SOURCE is to read, decided here and nowhere else: the grids handed over, per
		 * grid rather than per cut and with nothing else asked of it -- whether the record has anything there
		 * is the source's own question and not this raster's. Recall adds the fill margin, so this is the
		 * set itself.
		 *
		 * addon: every one of them, on screen or not. A per-grid frustum pre-reject stood here while the
		 * raster drew a square of dozens of grids; what is handed over now is the grids close enough to the
		 * camera's eye to be drawn whole and the few around the live terrain, and a grid of those left
		 * unbuilt for being out of view was drawn whole, with nothing in it, the moment a turning camera
		 * reached it. Frustum culling leaves out of the draw what is out of view. */
		List<Coord> held = new ArrayList<>();
		for(Coord g : grids) {
		    /* Ask the cache what it HOLDS rather than let getcut ask for it. MCache.getcut ends in
		     * getgrid, which on a miss queues a request -- harmless on a source nothing sends for,
		     * but it fills that queue with every unrecorded grid in the area and buries the one
		     * number :recall exists to report. Ground the character has never walked is simply not
		     * drawn -- and it is wanted all the same, because whether the record has anything there
		     * is the source's own question. */
		    if(AddonWidgets.loadedGrid(map, g) != null)
			held.add(g);
		}
		wantgrids = new HashSet<>(grids);
		Map<Coord, List<Coord>> gc = new HashMap<>();
		List<Coord> nc = new ArrayList<>();
		Map<Coord, Boolean> loaded = new HashMap<>();
		Map<Coord, Integer> exp = new HashMap<>();
		for(Coord g : held) {
		    Coord ul = g.mul(MCache.cutn);
		    for(int cy = 0; cy < MCache.cutn.y; cy++) {
			for(int cx = 0; cx < MCache.cutn.x; cx++) {
			    Coord cc = ul.add(cx, cy);
			    /* addon: no frustum test per cut. The ground is drawn a grid at a time (`merged`), so a
			     * visible grid holds every cut it has, and a turn of the camera does not change which cuts
			     * a grid is made of; frustum culling tests the grid's mesh as one box instead. */
			    /* addon: and only a cut whose mesh CAN be built: every grid it reads a tile of held.
			     * One on the edge of explored ground reads across into a grid the record never had,
			     * throws LoadingMap for good, and -- counted as in flight -- holds a slot of the build
			     * budget forever; enough of them and no other cut ever starts. */
			    if(!buildable(cc, loaded))
				continue;
			    /* addon: a cut the live raster is drawing is held all the same (the class comment above):
			     * built, and left out of what this raster draws (mergetick). */
			    gc.computeIfAbsent(g, k -> new ArrayList<>()).add(cc);
			    nc.add(cc);
			    exp.merge(g, 1, Integer::sum);
			}
		    }
		}
		setexpect(exp);
		gcuts = gc;
		cand = nc;
		cgrids = grids;
		cchseq = chseq;
	    }
	    final Coord cen = c.floor(tilesz).div(MCache.cutsz);
	    if(candnew || !cen.equals(sortcen)) {
		sortgrids(cen);
		sortcen = cen;
	    }
	    List<Coord> admitted = new ArrayList<>();
	    if(candnew)
		fullwalk(admitted);
	    else if(draw.size() < cand.size())
		admit(admitted);
	    maintick(chseq, gen, admitted);
	    drain();
	    mergetick(live);   // addon:
	    settled = settle(cand.size());   // addon:
	}

	/* addon: what each grid is to hold to be whole, and the grids whose count moved looked at again (mergetick). */
	private void setexpect(Map<Coord, Integer> exp) {
	    if(exp.equals(expect))
		return;
	    for(Map.Entry<Coord, Integer> e : exp.entrySet()) {
		if(!e.getValue().equals(expect.get(e.getKey())))
		    mdirty.add(e.getKey());
	    }
	    for(Coord g : expect.keySet()) {
		if(!exp.containsKey(g))
		    mdirty.add(g);
	    }
	    expect = exp;
	    mergegen++;
	}

	/* addon: the cuts let in, made again from the candidates: every one already built or in the scene -- keeping it costs
	 * nothing and dropping it would only have it rebuilt -- and, in order, as many still to build as the budget has in
	 * flight. The grids the view wants whole first, then the rest. The cuts let in that were not before go to
	 * `admitted`; one let go has the next tick visit every cut (mainfull). */
	private void fullwalk(List<Coord> admitted) {
	    Set<Coord> nd = new LinkedHashSet<>(), fl = new LinkedHashSet<>();
	    Map<Coord, Integer> nw = new HashMap<>();
	    gnext.clear();
	    for(int pass = 0; pass < 2; pass++) {
		for(Coord g : gorder) {
		    if(onscreen.contains(g) != (pass == 0))
			continue;
		    List<Coord> l = gcuts.get(g);
		    int next = -1;
		    for(int i = 0; i < l.size(); i++) {
			Coord cc = l.get(i);
			if(!main.cuts.containsKey(cc) && !map.cutbuilt(cc)) {
			    /* Not `break`: a cut already built and still in view is kept whatever the budget
			     * is. What is counted here is what has been started and has not yet arrived -- a cut
			     * still building has no entry in `cuts` -- so the budget is a target for how many
			     * are IN FLIGHT and not a quota for how many may begin in one tick.
			     *
			     * 120.4: and what has ALREADY ARRIVED costs nothing to admit, which is why the
			     * cache is asked and not just `cuts`. A mesh outlives the slot that drew it, so
			     * every cut this raster had built is still built when it comes back into the tree.
			     * Held grids and built meshes are the same promise made twice; a budget may bound
			     * what is begun, never what is resumed. */
			    if(fl.size() >= recallmaxbuild) {
				if(next < 0)
				    next = i;
				continue;
			    }
			    fl.add(cc);
			}
			nd.add(cc);
			nw.merge(g, 1, Integer::sum);
		    }
		    gnext.put(g, (next < 0) ? l.size() : next);
		}
	    }
	    for(Map.Entry<Coord, Integer> e : nw.entrySet()) {
		if(!e.getValue().equals(want.get(e.getKey())))
		    mdirty.add(e.getKey());
	    }
	    for(Coord g : want.keySet()) {
		if(!nw.containsKey(g))
		    mdirty.add(g);
	    }
	    want.clear();
	    want.putAll(nw);
	    for(Coord cc : draw) {
		if(!nd.contains(cc)) {
		    mainfull = true;
		    break;
		}
	    }
	    for(Coord cc : nd) {
		if(!draw.contains(cc))
		    admitted.add(cc);
	    }
	    flying.clear();
	    flying.addAll(fl);
	    retry.retainAll(nd);
	    draw.clear();
	    draw.addAll(nd);
	}

	/* addon: the cuts let in since the candidates were last made: as many as the budget has room for now, in the order
	 * fullwalk has them. A tick of a ground filling in lets in the cut or two that a build finishing made room for,
	 * and walks nothing else. */
	private void admit(List<Coord> admitted) {
	    for(Iterator<Coord> i = flying.iterator(); i.hasNext();) {
		Coord cc = i.next();
		if(main.cuts.containsKey(cc) || map.cutbuilt(cc))
		    i.remove();
	    }
	    if(flying.size() >= recallmaxbuild)
		return;
	    for(int pass = 0; pass < 2; pass++) {
		for(Coord g : gorder) {
		    if(onscreen.contains(g) != (pass == 0))
			continue;
		    List<Coord> l = gcuts.get(g);
		    int i = gnext.getOrDefault(g, 0);
		    for(; i < l.size(); i++) {
			Coord cc = l.get(i);
			if(draw.contains(cc))
			    continue;
			if(!main.cuts.containsKey(cc) && !map.cutbuilt(cc)) {
			    if(flying.size() >= recallmaxbuild) {
				gnext.put(g, i);
				return;
			    }
			    flying.add(cc);
			}
			draw.add(cc);
			admitted.add(cc);
			want.merge(g, 1, Integer::sum);
			mdirty.add(g);
		    }
		    gnext.put(g, i);
		}
	    }
	}

	/* addon: `main`'s tick, over the cuts that can have moved: the ones just let in, the ones still loading, and the
	 * ones whose mesh has just been built (MCache.builtlog). Every cut let in only when one was let go, the raster
	 * came into the scene, or the source or the ground settings moved (mainfull). */
	private void maintick(int chseq, int gen, List<Coord> admitted) {
	    java.util.Queue<Coord> log = map.builtlog;
	    if(log != null) {
		for(Coord cc; (cc = log.poll()) != null;) {
		    if(draw.contains(cc))
			watch.add(cc);
		}
	    }
	    if(!main.inscene()) {
		mainfull = true;
		return;
	    }
	    Loading last = null;
	    if(mainfull || (chseq != mtchseq) || (gen != mtgen)) {
		retry.clear();
		for(Coord cc : draw) {
		    Loading l = main.visit(cc);
		    if(l != null) {
			retry.add(cc);
			last = l;
		    }
		}
		main.prune();
		mainfull = false;
		mtchseq = chseq;
		mtgen = gen;
	    } else {
		Set<Coord> touch = new LinkedHashSet<>(retry);
		touch.addAll(admitted);
		touch.addAll(watch);
		for(Coord cc : touch) {
		    Loading l = main.visit(cc);
		    if(l != null) {
			retry.add(cc);
			last = l;
		    } else {
			retry.remove(cc);
		    }
		}
	    }
	    for(Iterator<Coord> i = watch.iterator(); i.hasNext();) {
		Coord cc = i.next();
		if(!draw.contains(cc) || !map.cutpending(cc))
		    i.remove();
	    }
	    main.lastload = last;
	}

	/* addon: what moved in `main` this tick handed on: to mergetick (the grids of it), to RecallClick (the cuts) and to
	 * the grids held (heldgrids). */
	private void drain() {
	    Set<Coord> ch = main.changed;
	    if(ch.isEmpty())
		return;
	    Set<Coord> gs = new HashSet<>();
	    for(Coord cc : ch) {
		clickdirty.add(cc);
		gs.add(cc.div(MCache.cutn));
	    }
	    ch.clear();
	    mdirty.addAll(gs);
	    Set<Coord> nh = null;
	    for(Coord g : gs) {
		boolean any = false;
		Coord ul = g.mul(MCache.cutn);
		for(int cy = 0; !any && (cy < MCache.cutn.y); cy++) {
		    for(int cx = 0; cx < MCache.cutn.x; cx++) {
			if(main.cuts.containsKey(ul.add(cx, cy))) {
			    any = true;
			    break;
			}
		    }
		}
		if(any != held.contains(g)) {
		    if(nh == null)
			nh = new HashSet<>(held);
		    if(any)
			nh.add(g);
		    else
			nh.remove(g);
		}
	    }
	    if(nh != null)
		held = nh;
	}

	/* addon: whether a tick left nothing to do: every cut it could build admitted and in the scene, none
	 * held back by the build budget or by a texture still loading, and every grid merged and in or out of
	 * the scene as it is to be. */
	private boolean settle(int ncand) {
	    if((ncand != draw.size()) || (main.cuts.size() != draw.size()) || (main.lastload != null))
		return(false);
	    if(!pending.isEmpty() || !unsettled.isEmpty())
		return(false);
	    for(Map.Entry<Coord, Merged> e : merged.entrySet()) {
		if(shown.contains(e.getKey()) && (e.getValue().slot == null))
		    return(false);
	    }
	    return(true);
	}

	/* addon: are all the grids this cut's mesh reads held? MapMesh reads its own tiles, the corner
	 * heights one past them, and dotrans one tile across every edge -- so the cut's tiles grown by one
	 * each way, which reaches at most the four grids around one corner. */
	boolean buildable(Coord cc, Map<Coord, Boolean> loaded) {
	    Coord tul = cc.mul(MCache.cutsz).sub(1, 1);
	    Coord tbr = cc.add(1, 1).mul(MCache.cutsz);
	    Coord glo = tul.div(MCache.cmaps), ghi = tbr.div(MCache.cmaps);
	    for(int y = glo.y; y <= ghi.y; y++) {
		for(int x = glo.x; x <= ghi.x; x++) {
		    Coord g = Coord.of(x, y);
		    Boolean has = loaded.get(g);
		    if(has == null)
			loaded.put(g, has = (AddonWidgets.loadedGrid(map, g) != null));
		    if(!has)
			return(false);
		}
	    }
	    return(true);
	}

	private long dist2(Coord a, Coord b) {
	    long dx = a.x - b.x, dy = a.y - b.y;
	    return((dx * dx) + (dy * dy));
	}

	/* addon: the order the candidates are let in: the grids nearest the camera's cut first and a grid's cuts together,
	 * nearest first -- so each grid comes whole, to be merged and drawn, before the next one starts (a cut-by-cut order
	 * had every grid half built at once). The grids the view wants whole go before the rest as they are let in (admit),
	 * so a turning camera, which moves which grids those are, sorts nothing. */
	private Coord sortcen = null;
	private void sortgrids(Coord cen) {
	    Coord half = MCache.cutn.div(2);
	    final Map<Coord, Long> gd = new HashMap<>();
	    for(Coord g : gcuts.keySet())
		gd.put(g, dist2(g.mul(MCache.cutn).add(half), cen));
	    List<Coord> go = new ArrayList<>(gcuts.keySet());
	    go.sort((a, b) -> {
		    int r = Long.compare(gd.get(a), gd.get(b));
		    if(r != 0)
			return(r);
		    if(a.x != b.x)
			return(Integer.compare(a.x, b.x));
		    return(Integer.compare(a.y, b.y));
		});
	    gorder = go;
	    for(Map.Entry<Coord, List<Coord>> e : gcuts.entrySet()) {
		List<Coord> l = e.getValue();
		l.sort((a, b) -> Long.compare(dist2(a, cen), dist2(b, cen)));
		int i = 0;
		while((i < l.size()) && draw.contains(l.get(i)))
		    i++;
		gnext.put(e.getKey(), i);
	    }
	}

	/* addon: a cut of a grid the view wants whole is asked for as the live terrain's are; one held ahead of the view --
	 * for a turn of the camera, for the live ground to walk into -- asks for nothing, and is built when nothing that
	 * asks is waiting. A grid coming on screen raises its cuts at their next tick. */
	int loadprio(Coord cc) {
	    return(onscreen.contains(cc.div(MCache.cutn)) ? 5 : -1);
	}

	/* Everything the budget left out leaves the scene here, and so does everything that left the
	 * view: Grid.tick removes the slot of every cut this refuses, and of every cut outside `area`. */
	boolean skipcut(Coord cc) {
	    return(!draw.contains(cc));
	}

	/* 120.4: which GRIDS this raster is holding a cut of, which is what the source may not drop. `cuts`
	 * holds a cut exactly while that cut's mesh is in the scene, so it -- and not what was drawn, or
	 * wanted, or asked for -- is the authority: a grid dropped under one of these entries would dispose
	 * the very mesh its slot goes on drawing. Read after main.tick() has run, so it is this tick's. */
	Set<Coord> heldgrids() {
	    /* addon: kept a grid at a time as cuts move (drain) -- and so the same object while none of it moves, which the
	     * source takes as nothing new (Recall.want), as it does the wanted grids, made anew only when they change. */
	    drain();
	    return(held);
	}
	private Set<Coord> held = Collections.emptySet();

	/* addon: how many cuts this raster draws of what it holds: of the candidates, every one of a grid drawn whole
	 * that the live raster is not drawing. Asked by :recall and the profiler alone, so counted when asked, and
	 * not by every tick of a moving camera. */
	int nwanted() {
	    Set<Coord> shown = this.shown, live = this.tlive;
	    int n = 0;
	    for(Coord cc : cand) {
		if(shown.contains(cc.div(MCache.cutn)) && ((live == null) || !live.contains(cc)))
		    n++;
	    }
	    return(n);
	}

	/* 120.3: and this ground is not the ground anything stands on. grounddrawn() answers out of the live
	 * Terrain's cut map alone, so every cut of this raster that comes or goes would wake the addon
	 * layer's free-entity placement pass for a set of cuts it never reads -- a false wake five times a
	 * second before, and one every ctick now that this ticks on the frame. */
	boolean liveground() {
	    return(false);
	}

	public void added(RenderTree.Slot slot) {
	    slot.add(main);
	    super.added(slot);
	    /* addon: and it has taken nothing up in the scene yet, whatever its last tick out of it settled on: that one
	     * (droprecall) emptied it over the grids it was handed then, which the far ground hands over again. */
	    settled = false;
	    mainfull = true;
	}
    }

    private void droprecall() {
	if(s_recall != null) {
	    s_recall.remove();
	    s_recall = null;
	    io.brodgar.addon.AddonManager.groundChanged();   // addon: the remembered ground left the scene
	}
	if(s_lod != null) {
	    s_lod.remove();
	    s_lod = null;
	}
	if(s_recallclick != null) {
	    s_recallclick.remove();
	    s_recallclick = null;
	}
	if(s_lodclick != null) {
	    s_lodclick.remove();
	    s_lodclick = null;
	}
	/* 120.6: and what it says it wants goes out with it, because a raster out of the scene is not
	 * ticked -- there is no centre to tick it on and nothing drawn to tick it for -- so every number
	 * its last tick left behind would stand for as long as it stays out. Cuts drawn falls to zero of
	 * its own accord (Grid.removed clears the cut map, which is what recallcutsdrawn reads), and cuts
	 * wanted would not: an addon polling the pair would read nothing drawn against a want that never
	 * moves, which is the one shape those two numbers exist to rule out. The counters' page calls all
	 * three of its gauges what is held, drawn and wanted RIGHT NOW, and this is the drawn side saying
	 * it -- the read side already says it in recalltick's own branch, where want(null) tells the
	 * source the same thing. The centre is what tick() zeroes on when it has none, so this is that
	 * same zeroing rather than a second copy of it, and it belongs here rather than in that branch
	 * because every caller of this takes the raster out of the scene: a dormant view drops it too. */
	if(recallterrain != null) {
	    recallterrain.center = null;
	    recallterrain.tick();
	}
    }

    /* addon: the grids the live terrain is drawing, in session grid coords: the far ground leaves them to
     * the full-detail raster, which yields every live cut. */
    private Set<Coord> livegrids() {
	return(areagrids(0));
    }

    /* addon: and the grids it can walk into before one of them could be built: its area grown by
     * recallnear cuts on every side. The far ground holds every level-one cell over them whole in advance
     * (RecallLod), since nothing coarser may stand in for a cell the live ground has reached. Two cuts are
     * fifty tiles, seconds of travel at any pace, against the fraction of a second a cell takes to build. */
    private static final int recallnear = 2;
    private Set<Coord> neargrids() {
	return(areagrids(recallnear));
    }

    private Set<Coord> areagrids(int grow) {
	Area a = terrain.area;
	if(a == null)
	    return(Collections.emptySet());
	Set<Coord> ret = new HashSet<>();
	Coord lo = a.ul.sub(grow, grow).div(MCache.cutn), hi = a.br.sub(1, 1).add(grow, grow).div(MCache.cutn);
	for(int y = lo.y; y <= hi.y; y++) {
	    for(int x = lo.x; x <= hi.x; x++)
		ret.add(Coord.of(x, y));
	}
	return(ret);
    }

    private void recalltick() {
	GameUI gui = getparent(GameUI.class);
	MiniMap mm = (gui == null) ? null : gui.mmap;
	if(mm == null) {
	    droprecall();
	    return;
	}
	if(recall == null)
	    recall = new io.brodgar.session.Recall(glob.sess);
	/* Where the ground is read around. The RTS camera is the one that leaves the character, and it
	 * says where it looks; every other camera is bolted to the player, where getcc() says the same
	 * thing. */
	Coord2d c = null;
	if(camera instanceof RTSCam)
	    c = ((RTSCam)camera).center();
	if(c == null) {
	    try {
		c = new Coord2d(getcc());
	    } catch(Loading e) {
		/* No player yet, or no ground under them: nothing to centre a read on. */
	    }
	}
	/* 133.1: and where the CHARACTER is, in session grid coords, which is not where the camera is
	 * looking. The source proves its base against live grids it names, and the ground under the
	 * character is the one place both the live cache and the record are certain to have something:
	 * GameUI.mapfiletick writes that grid to the record within a second of arriving, and the server has
	 * just streamed it. The camera can be panned over ground never streamed at all, and `c` above is
	 * the camera's. */
	Coord plgc = null;
	try {
	    plgc = new Coord2d(getcc()).floor(MCache.tilesz).div(MCache.cmaps);
	} catch(Loading e) {
	    /* No player yet, or no ground under them: no witness this tick, and the next one has it. */
	}
	/* 120.2: the base first, the read LAST, and the decision between them. The base has to be this
	 * tick's -- a re-base found here must take the ground out of the scene in the same frame and not
	 * the next one -- and what is read is what the raster asks for, which it cannot say until it has
	 * been told whether it is in the scene at all. */
	recall.tick(mm, plgc);
	/* addon: the raster is the client's view distance, so it stands under EVERY camera: the RTS
	 * camera's reach off the character and every other camera's reach past the streamed ring alike.
	 * The live Terrain's cuts are yielded either way (RecallTerrain.tick), so around the character it
	 * adds nothing but the ground beyond them.
	 *
	 * It comes out with the switch, and whenever the source cannot vouch for where its ground goes.
	 * Walking into a house or a cave re-bases the session coordinate space while sessloc still names the segment just
	 * left, and everything read through that offset is now ground drawn somewhere it never was --
	 * which is worse than no ground at all. It returns of its own accord once a sweep has proved the
	 * new base, and in the right place. */
	/* addon: ONE read of the proof, and everything below is decided on it. A sweep can fail the proof
	 * from its own thread at any moment (Recall.sweep), so asking once here and again at the far ground
	 * is two answers -- and a proof that fails between them handed the far ground a null base. */
	io.brodgar.session.Recall.Base proved = recall.base();
	if(!recallon || (c == null) || (proved == null)) {
	    /* Out of the scene FIRST, and everything that can dispose a mesh after it: Grid.removed clears
	     * the cut map, so from here this raster is holding nothing, which is what lets both of the calls
	     * below dispose freely. A raster still in the tree holding a cut goes on drawing it. */
	    droprecall();
	    /* 120.2: nothing is wanted and nothing is read. 120.4: and nothing is dropped for it either --
	     * what was built stands where it was, so the camera coming back to this ground draws it with
	     * nothing to rebuild. Only the cap ever drops a grid, and nothing here moved it.
	     *
	     * What is held goes over all the same, and it is not the same question as what is wanted: this
	     * branch is the one a range written down while the camera is elsewhere arrives on, and the cap it
	     * moved is free to drop a grid the moment it is asked. The line above says that set is empty; this
	     * says it whatever the line above did. */
	    recall.want(null, (recallterrain == null) ? null : recallterrain.heldgrids());
	    recall.release();
	    /* The sweep still runs, and must: it is the sweep that proves the base, and until one has, this
	     * branch is the only branch there is. */
	    recall.read();
	    return;
	}
	if(recallterrain == null)
	    recallterrain = new RecallTerrain(recall.map);
	if(s_recall == null) {
	    /* ShadowMap.ShadowList.add mirrors every lit slot into the shadow pass and skips only one
	     * carrying maskshadow, so without this every recalled cut is rasterized twice -- for a shadow
	     * box of 750 units around the player that this ground is, by construction, outside of. */
	    /* No lockstate() here, unlike a SessionView's slot: what locks a descendant is a Composited gob
	     * or a click-map cut, and this subtree holds neither -- only MapMesh cuts, exactly as the
	     * plain Terrain slot beside it does. Locking a slot whose state has already been used throws,
	     * and adding the node is what uses it. */
	    s_recall = basic.add(recallterrain, ShadowMap.maskshadow);
	    io.brodgar.addon.AddonManager.groundChanged();   // addon: ...and entered it, holding what it held
	}
	if(recalllod == null)
	    recalllod = new io.brodgar.session.RecallLod();
	if(s_lod == null)
	    s_lod = basic.add(recalllod, ShadowMap.maskshadow);
	/* addon: its click pass too, before it ticks: the tick is what puts a cell into it, and a tick finding nothing
	 * moved puts nothing in, so a cell put in the scene with the click pass not there yet stayed unclickable. */
	if(s_lodclick == null)
	    s_lodclick = clmaptree.add(recalllod.clicks);
	/* addon: the far ground first, because it decides which grids are drawn whole: the ones close enough
	 * to the camera's eye that anything coarser would show, the ones over live ground, and the ones still
	 * drawn whole while what replaces them is built -- so the two never draw the same ground, and neither
	 * takes a piece away before the other has it. */
	io.brodgar.session.RecallLod.View lview = recallview();
	if(lview != null) {
	    final RecallTerrain rt = recallterrain;
	    recalllod.tick(proved, c, recallrange, loddist / 100.0, livegrids(), neargrids(), lview, rt::ready, rt.mergegen);
	}
	recallterrain.grids = recalllod.detail;
	recallterrain.shown = recalllod.shown;
	recallterrain.onscreen = recalllod.onscreen;   // addon: built first
	/* 120.3: every ctick, and no clock of its own. What the raster decides is what it is holding in
	 * flight, so the rate it is asked at IS the rate a finished build is replaced at: at a fifth of a
	 * second a mesh that took five milliseconds leaves its slot in the budget idle for the other
	 * hundred and ninety-five, and the whole feature's throughput is the budget over the period rather
	 * than over the build. What made 5 Hz the affordable rate was a frustum test per cut of a square
	 * far larger than the live raster's; the pre-reject in the tick below is per GRID, so the walk is
	 * a few dozen box tests and belongs on the frame.
	 *
	 * It also makes the trim square and the drawn square move together whatever moved them -- the
	 * camera or the range setting itself. Recall.tick above has already trimmed to this tick's square,
	 * and the raster follows in the same frame, so no frame is drawn holding a cut of a grid just
	 * disposed. */
	recallterrain.center = c;
	recallterrain.tick();
	if(recallclick == null)
	    recallclick = new RecallClick(recall.map);
	if(s_recallclick == null)
	    s_recallclick = clmaptree.add(recallclick);
	recallclick.tick();
	/* 120.2: what the raster just decided it wants is what the source reads, and it is handed over
	 * here rather than taken, so there is one place the wiring is stated. 120.4: and what it is holding
	 * goes over with it, because that is what the source's own budget may not drop. Both after the tick
	 * above and never before -- the cut map it reads is the one that tick just settled. */
	recall.want(recallterrain.wantgrids, recallterrain.heldgrids());
	recall.read();
    }

    /* rts: every frame, unlike sessiontick() -- an animated pose that is 200ms stale is a visible jump. */
    public void gtick(Render out) {
	super.gtick(out);
	if(dormant || sessionviews.isEmpty())
	    return;
	for(SessionView fv : sessionviews.values())
	    fv.gtick(out);
    }

    private void sessiontick() {
	/* The cut set under a member changes when it walks across a cut boundary, which at running pace
	 * is a few times a second at most -- and maintaining it means a getcut() and a map lookup for
	 * every cut of a 7x7 patch, three times over (terrain, flavour objects, click geometry), per
	 * member, per frame. Five times a second delays a new cut appearing by 200ms and nothing else. */
	double now = Utils.rtime();
	if((now - lastsession) < 0.2)
	    return;
	lastsession = now;
	sessiontick2();
    }

    private void sessiontick2() {
	List<io.brodgar.session.Sessions.View> vs = io.brodgar.session.Sessions.views();
	if(vs.isEmpty() && sessionviews.isEmpty())
	    return;
	/* The anchor's own terrain claims its ground before anyone else is asked, so a member never
	 * draws over the session that is actually on screen. */
	Set<Coord> claimed = new HashSet<>();
	Area own = terrain.area;
	if(own != null) {
	    for(Coord cc : own)
		claimed.add(cc);
	}
	Set<String> live = new HashSet<>();
	for(io.brodgar.session.Sessions.View v : vs) {
	    live.add(v.user);
	    SessionView fv = sessionviews.get(v.user);
	    /* A relog gives the member a new Glob and a new frame: the old node is not adjustable, it
	     * is wrong. Drop it and build again. */
	    if((fv != null) && ((fv.mglob != v.glob) || !fv.off.equals(v.offset))) {
		fv.remove();
		sessionviews.remove(v.user);
		fv = null;
	    }
	    if(fv == null)
		sessionviews.put(v.user, fv = new SessionView(v.glob, v.plgob, v.offset));
	    fv.tick(claimed);
	}
	for(Iterator<Map.Entry<String, SessionView>> i = sessionviews.entrySet().iterator(); i.hasNext();) {
	    Map.Entry<String, SessionView> e = i.next();
	    if(!live.contains(e.getKey())) {
		e.getValue().remove();
		i.remove();
	    }
	}
	fvorder = sessionviews.values().toArray(new SessionView[0]);
    }

    public class Overlay extends MapRaster {
	final OverlayInfo id;
	int rc = 0;
	boolean used;

	final Grid base = new Grid<RenderTree.Node>() {
		RenderTree.Node getcut(Coord cc) {
		    return(map.getolcut(id, cc));
		}
	    };
	final Grid outl = new Grid<RenderTree.Node>() {
		RenderTree.Node getcut(Coord cc) {
		    return(map.getololcut(id, cc));
		}
	    };

	/* addon: (118.1) the slot added() put id.mat() into. A uniform is baked at slot construction and never
	 * re-read, so a material that has changed reaches the screen only as a NEW state pushed through the
	 * slot it went in by -- and added() is the one place upstream reads id.mat() at all. Kept here so an
	 * overlay whose material is computed rather than loaded (a hafen.virtual() patch, whose carve moves with the
	 * ring) can re-push without re-cutting a single tile. Null while this overlay is in no scene. */
	private RenderTree.Slot matslot;

	private Overlay(OverlayInfo id) {
	    this.id = id;
	}

	/* addon: (119.4) A MARK COSTS THE CUTS IT COVERS. Upstream asks getolcut for every cut of the drawn
	 * area -- 25 of them, each taking MCache's grids lock -- per overlay, per frame, and getolcut lays a
	 * mesh for the cuts the mask reaches and caches a null for the rest. A patch covers one or two cuts,
	 * so the other twenty-odd are a lock and two map lookups to be told there is nothing there, over
	 * again for every mark that is down. Ask the cache which cuts the mask can reach instead; Grid.tick
	 * removes the slot of every cut this refuses, exactly as it does for the ground the frustum culls.
	 *
	 * The area is the cut's own tiles with a ONE-TILE MARGIN, which is the wider of the two the pair
	 * reads: makeol reads Area.sized(ul, sz) and makeolol that same area's margin(1). One test serves
	 * both grids, and it is the outline's, so the base is never skipped where the outline would draw. */
	boolean skipcut(Coord cc) {
	    return(!map.olreaches(id, Area.sized(cc.mul(MCache.cutsz), MCache.cutsz).margin(1)));
	}

	void tick() {
	    super.tick();
	    if(area != null) {
		base.tick();
		outl.tick();
	    }
	}

	public void added(RenderTree.Slot slot) {
	    matslot = slot.add(base, id.mat());   // addon: (118.1) kept -- see matslot
	    Material omat = id.omat();
	    if(omat != null)
		slot.add(outl, omat);
	    super.added(slot);
	}

	/* addon: (118.1) re-read id.mat() and push it through the slot it went in by. */
	void rematerial() {
	    if(matslot == null)
		return;
	    try {
		/* cstate, not ostate: this REPLACES what added() put in, rather than layering a second copy of
		 * the same states over it. */
		matslot.cstate(id.mat());
	    } catch(RuntimeException e) {
		/* the scene went away under it (relog): there is nothing left to push into */
	    }
	}

	public void removed(RenderTree.Slot slot) {
	    matslot = null;   // addon: (118.1)
	    super.removed(slot);
	}

	public Loading loading() {
	    Loading ret = super.loading();
	    if(ret != null)
		return(ret);
	    if((ret = base.lastload) != null)
		return(ret);
	    return(null);
	}

	public void remove() {
	    slot.remove();
	}
    }

    private final Map<String, Integer> oltags = new HashMap<>();
    private final Map<OverlayInfo, Overlay> ols = new HashMap<>();
    {oltags.put("show", 1);}
    private void oltick() {
	try {
	    for(Overlay ol : ols.values())
		ol.used = false;
	    if(terrain.area != null) {
		for(OverlayInfo id : glob.map.getols(terrain.area.mul(MCache.cutsz))) {
		    boolean vis = false;
		    synchronized(oltags) {
			for(String tag : id.tags()) {
			    if(oltags.containsKey(tag)) {
				vis = true;
				break;
			    }
			}
		    }
		    if(vis) {
			Overlay ol = ols.get(id);
			if(ol == null) {
			    try {
				basic.add(ol = new Overlay(id));
				ols.put(id, ol);
			    } catch(Loading l) {
				l.boostprio(2);
				continue;
			    }
			}
			ol.used = true;
		    }
		}
	    }
	    for(Iterator<Overlay> i = ols.values().iterator(); i.hasNext();) {
		Overlay ol = i.next();
		if(!ol.used) {
		    ol.remove();
		    i.remove();
		}
	    }
	} catch(Loading l) {
	    l.boostprio(2);
	}
	for(Overlay ol : ols.values())
	    ol.tick();
    }

    /* addon: (118.1) an overlay's MATERIAL has changed -- re-push it, without touching a tile. The only way in
     * from outside `haven`, for the one overlay kind whose material is computed rather than loaded off a .res
     * (a hafen.virtual() patch). A no-op when nothing is drawing that overlay yet, which is the ordinary case for
     * an overlay registered a frame before oltick next runs: the add reads id.mat() itself. UI thread, like
     * oltick, and it never mutates `ols`. */
    public void rematerial(MCache.OverlayInfo id) {
	Overlay ol = ols.get(id);
	if(ol != null)
	    ol.rematerial();
    }

    private static final Material gridmat = new Material(new BaseColor(255, 255, 255, 48), States.maskdepth, new MapMesh.OLOrder(null),
							 Location.xlate(new Coord3f(0, 0, 0.5f))   /* Apparently, there is no depth bias for lines. :P */
							 );
    private class GridLines extends MapRaster {
	final Grid grid = new Grid<RenderTree.Node>() {
		RenderTree.Node getcut(Coord cc) {
		    return(map.getcut(cc).grid());
		}
	    };

	private GridLines() {}

	void tick() {
	    super.tick();
	    if(area != null)
		grid.tick();
	}

	public void added(RenderTree.Slot slot) {
	    slot.ostate(gridmat);
	    slot.add(grid);
	    super.added(slot);
	}

	public void remove() {
	    slot.remove();
	}
    }

    GridLines gridlines = null;
    public void showgrid(boolean show) {
	if((gridlines == null) && show) {
	    basic.add(gridlines = new GridLines());
	} else if((gridlines != null) && !show) {
	    gridlines.remove();
	    gridlines = null;
	}
    }

    static class MapClick extends Clickable {
	final MapMesh cut;
	/* addon: the tiles the click's 0..1 location spans, and the map they are the tiles of -- a cut's
	 * own, or a far cell's of the view distance, which has no cut and whose tiles are the session's. */
	final Coord ul, sz;
	final MCache map;

	MapClick(MapMesh cut) {
	    this.cut = cut;
	    this.ul = cut.ul;
	    this.sz = cut.sz;
	    this.map = cut.map;
	}

	MapClick(Coord ul, Coord sz) {
	    this.cut = null;
	    this.ul = ul;
	    this.sz = sz;
	    this.map = null;
	}

	public String toString() {
	    return(String.format("#<mapclick %s>", (cut != null) ? cut : (ul + "+" + sz)));
	}
    }

    /* addon: a far cell of the view distance made clickable: `mesh` carries ClickLocation's per-vertex
     * 0..1 location over the `sz` tiles from `ul`, in session tile coords. */
    public static RenderTree.Node farclick(Coord ul, Coord sz, RenderTree.Node mesh) {
	return(new MapClick(ul, sz).apply(mesh));
    }

    private final ClickMap clickmap;
    private class ClickMap extends MapRaster {
	ClickMap() {super();}
	ClickMap(MCache map) {super(map);}   // rts: (F7)

	final Grid grid = new Grid<MapMesh>() {
		MapMesh getcut(Coord cc) {
		    return(map.getcut(cc));
		}
		RenderTree.Node produce(MapMesh cut) {
		    return(new MapClick(cut).apply(cut.flat));
		}
	    };

	void tick() {
	    super.tick();
	    if(area != null) {
		grid.tick();
	    }
	}

	public void added(RenderTree.Slot slot) {
	    slot.add(grid);
	    super.added(slot);
	}

	public Loading loading() {
	    Loading ret = super.loading();
	    if(ret != null)
		return(ret);
	    if((ret = grid.lastload) != null)
		return(ret);
	    return(null);
	}
    }

    public String camstats() {
	String cc;
	try {
	    Coord3f c = getcc();
	    cc = String.format("(%.1f %.1f %.1f)", c.x / tilesz.x, c.y / tilesz.y, c.z / tilesz.x);
	} catch(Loading l) {
	    cc = "<nil>";
	}
	return(String.format("C: %s, Cam: %s", cc, camera.stats()));
    }

    public String stats() {
	String ret = String.format("Tree %s", tree.stats());
	if(back != null)
	    ret = String.format("%s, Inst %s, Draw %s", ret, instancer.stats(), back.stats());
	if(frustum != null)   // addon: frustum culling -- left out of the draw / tested at all
	    ret = String.format("%s, Cull %,d/%,d", ret, frustum.culled(), frustum.cullable());
	return(ret);
    }

    /* addon: frustum culling, on the Performance page's setting. */
    protected boolean frustumcull() {
	return((ui != null) && ui.gprefs.frustumcull.val);
    }

    private Coord3f smapcc = null;
    private ShadowMap.ShadowList slist = null;
    private ShadowMap smap = null;
    private double lsmch = 0;
    private void updsmap(DirLight light) {
	boolean usesdw = ui.gprefs.lshadow.val;
	int sdwres = ui.gprefs.shadowres.val;
	sdwres = (sdwres < 0) ? (2048 >> -sdwres) : (2048 << sdwres);
	if(usesdw) {
	    /* addon: (terrain loading) the list and the map are made BEFORE the camera is asked for its
	     * ground, not after: attaching the shadow list walks every slot the tree holds, compiling a shadow
	     * program for each, and done on the first tick with a camera that was the whole terrain at once.
	     * Done on a black frame it is an empty walk, and the shadow slots compile one by one as the cuts
	     * arrive. Only the map's placement below needs the camera. */
	    if(smap == null) {
		if(instancer == null)
		    return;
		slist = new ShadowMap.ShadowList(instancer);
		smap = new ShadowMap(new Coord(sdwres, sdwres), 750, 5000, 1);
	    }
	    Coord3f dir, cc;
	    try {
		dir = new Coord3f(-light.dir[0], -light.dir[1], -light.dir[2]);
		cc = getcc().invy();
	    } catch(Loading l) {
		return;
	    }
	    if(smap.lbuf.w != sdwres) {
		smap.dispose();
		smap = new ShadowMap(new Coord(sdwres, sdwres), 750, 5000, 1);
		smapcc = null;
		basic(ShadowMap.class, null);
	    }
	    smap = smap.light(light);
	    boolean ch = false;
	    double now = Utils.rtime();
	    if((smapcc == null) || (smapcc.dist(cc) > 50)) {
		smapcc = cc;
		ch = true;
	    } else {
		if(now - lsmch > 0.1)
		    ch = true;
	    }
	    if(ch || !smap.haspos()) {
		smap = smap.setpos(smapcc.add(dir.neg().mul(1000f)), dir);
		lsmch = now;
	    }
	    basic(ShadowMap.class, smap);
	} else {
	    if(smap != null) {
		instancer.remove(slist);
		smap.dispose(); smap = null;
		slist.dispose(); slist = null;
		basic(ShadowMap.class, null);
	    }
	    smapcc = null;
	    smapdrawn = null;   // addon:
	}
    }

    /* addon: THE SHADOW MAP IS DRAWN EVERY OTHER FRAME. Its texture keeps the last frame's depth, and the
     * scene reads it through the ShadowMap state's own light camera, so a frame that skips the render reads a
     * map drawn one frame earlier from the very same camera -- the only thing it misses is how far a moving or
     * animated caster got in that one frame. A map whose camera has moved since (the player walked past the
     * 50 units updsmap waits for, or the sun turned) is drawn in the same frame, never skipped: that is
     * ShadowMap.samezone, which compares the camera rather than the object: every new sun brings a new ShadowMap
     * (ShadowMap.light compares by identity), and amblight() makes a new sun whenever its colours move, which do
     * not move the map. Half the shadow pass's draw calls and GPU time, for one frame of lag. */
    private ShadowMap smapdrawn = null;
    private boolean smapskip = false;
    /* addon: for `instcensus`: shadow maps drawn, how many of those were from a light camera other than the
     * last one's, and how many suns amblight() put in the scene. */
    private long nsmapdraws = 0, nsmapmoves = 0, nsuns = 0;

    private void drawsmap(Render out) {
	// addon: the "shadow" named pass (spec 019, task 019.6) -- smap.update is the ENTIRE shadow render in
	// one call, which is what makes "what do shadows cost me" answerable as a number. With shadows off
	// there is no shadow map and the pass is never opened, so its row falls to zero along with the GPU
	// frame time -- the headline check of this task.
	if(smap != null) {
	    if(smapskip && smap.samezone(smapdrawn)) {   // addon: every other frame
		smapskip = false;
		return;
	    }
	    nsmapdraws++;
	    if(!smap.samezone(smapdrawn))
		nsmapmoves++;
	    io.brodgar.prof.Passes.begin(out, io.brodgar.prof.Passes.SHADOW);
	    try {
		smap.update(out, slist);
	    } finally {
		io.brodgar.prof.Passes.end(out, io.brodgar.prof.Passes.SHADOW);
	    }
	    smapdrawn = smap;   // addon: and the next frame may skip
	    smapskip = true;
	}
    }

    public DirLight amblight = null;
    private RenderTree.Slot s_amblight = null;
    /* addon: what the sun standing in the scene was built from. This is asked every tick, and the server's light
     * holds still but for its two-second turns (Glob.ticklight), the improved sky's turns only a quarter of a degree at a time;
     * building a new DirLight every tick anyway took the sun out of the scene and put it back each frame, and
     * handed updsmap a new ShadowMap state for it, which every shadowed program re-read its uniforms for. A sun
     * whose values are the ones already standing is left standing. */
    private Object[] sunkey = null;
    private void amblight() {
	synchronized(glob) {
	    io.brodgar.ambience.Ambience.Sun pv = io.brodgar.ambience.Ambience.sun(glob);   // addon: ambience -- the improved sky's day and night
	    double bt = brightness - brightmin;   // addon: brightness
	    Object[] key = (pv != null) ? new Object[] {pv.amb, pv.dif, pv.spc, pv.elev, pv.ang, bt} :
		(glob.lightamb != null) ? new Object[] {glob.lightamb, glob.lightdif, glob.lightspc, glob.lightelev, glob.lightang, bt} :
		null;
	    if(Arrays.equals(key, sunkey) && ((key == null) == (s_amblight == null)))   // addon: the same sun
		return;
	    sunkey = key;
	    nsuns++;   // addon: for `instcensus`
	    if(pv != null) {
		amblight = new DirLight(brighten(pv.amb, brightamb, bt), brighten(pv.dif, brightdif, bt), brighten(pv.spc, brightspc, bt),
					Coord3f.o.sadd(pv.elev, pv.ang, 1f));
		amblight.prio(100);
	    } else if(glob.lightamb != null) {
		amblight = new DirLight(brighten(glob.lightamb, brightamb, bt), brighten(glob.lightdif, brightdif, bt), brighten(glob.lightspc, brightspc, bt),
					Coord3f.o.sadd((float)glob.lightelev, (float)glob.lightang, 1f));
		amblight.prio(100);
	    } else {
		amblight = null;
	    }
	}
	if(s_amblight != null) {
	    s_amblight.remove();
	    s_amblight = null;
	}
	if(amblight != null)
	    s_amblight = basic.add(amblight);
    }

    public static class LightCompiler {
	public final GSettings gprefs;
	private final Lighting.LightGrid zgrid;
	private final int maxlights;

	public LightCompiler(GSettings gprefs) {
	    this.gprefs = gprefs;
	    if(gprefs == null) {
		zgrid = null;
		maxlights = 0;
	    } else {
		maxlights = gprefs.maxlights.val;
		if(gprefs.lightmode.val == GSettings.LightMode.ZONED) {
		    zgrid = new Lighting.LightGrid(64, 64, 64);
		    if(maxlights != 0)
			zgrid.maxlights = maxlights;
		} else {
		    zgrid = null;
		}
	    }
	}

	public boolean valid(GSettings prefs) {
	    return((prefs == gprefs) ||
		   (((prefs == null) == (gprefs == null)) &&
		    (prefs.lightmode.val == gprefs.lightmode.val) &&
		    (prefs.maxlights.val == gprefs.maxlights.val)));
	}

	public Pipe.Op compile(Object[][] params, Projection proj) {
	    if(zgrid == null) {
		Lighting.SimpleLights ret = new Lighting.SimpleLights(params);
		if(maxlights != 0)
		    ret.maxlights = maxlights;
		return(ret);
	    } else {
		return(zgrid.compile(params, proj));
	    }
	}
    }

    private LightCompiler lighting;
    /* addon: what the light state standing in `basic` was compiled from: the lights' parameters, the projection and
     * the compiler. PView.draw asks for the state every frame, and upstream compiled it anew each time whatever
     * had moved -- for ZONED lighting a whole new 64x64x64 cell grid, two new textures uploaded while the last pair
     * was deleted, and a new state every program re-read its light uniforms for. It depends on those three alone,
     * so while none of them moves (the camera still, no light moving) the state already standing is kept. It must
     * still be the one standing: `basic` is asked, so a state anybody else took out is compiled again. */
    private Object[][] lightparams = null;
    private Projection lightproj = null;
    private Pipe.Op lightstate = null;
    private int lightgen = 0;
    protected void lights() {
	GSettings gprefs = basic.state().get(GSettings.slot);
	if((lighting == null) || !lighting.valid(gprefs)) {
	    basic(Light.class, null);
	    lighting = new LightCompiler(gprefs);
	    lightstate = null;   // addon: a new compiler compiles anew
	}
	Projection proj = (camera == null) ? new Projection(Matrix4f.id) : camera.proj;
	Object[][] params = lights.params();
	int gen = io.brodgar.ambience.Ambience.lightgen;   // addon: what the light's uniforms read moved (Ambience.celscale)
	if((lightstate != null) && (basic(Light.class) == lightstate) && Utils.eq(proj, lightproj) && Arrays.deepEquals(params, lightparams) && (gen == lightgen))
	    return;   // addon: nothing it was compiled from has moved
	lightgen = gen;
	lightparams = lightcopy(params);
	lightproj = proj;
	basic(Light.class, lightstate = Pipe.Op.compose(lights, lighting.compile(params, proj)));
    }

    /* addon: the parameters as they were, each float[] copied: a light's colours are its own arrays, handed out
     * as they are, so one that changed them in place would otherwise compare equal to itself. */
    private static Object[][] lightcopy(Object[][] params) {
	Object[][] ret = new Object[params.length][];
	for(int i = 0; i < params.length; i++) {
	    Object[] p = params[i].clone();
	    for(int o = 0; o < p.length; o++) {
		if(p[o] instanceof float[])
		    p[o] = ((float[])p[o]).clone();
	    }
	    ret[i] = p;
	}
	return(ret);
    }

    public static final Uniform amblight_idx = new Uniform(Type.INT, p -> {
	    DirLight light = ((MapView)((WidgetContext)p.get(RenderContext.slot)).widget()).amblight;
	    Light.LightList lights = p.get(Light.lights);
	    int idx = -1;
	    if(light != null)
		idx = lights.index(light);
	    return(idx);
	}, RenderContext.slot, Light.lights);

    private final Map<RenderTree.Node, RenderTree.Slot> rweather = new HashMap<>();
    private void updweather() {
	Glob.Weather[] wls = glob.weather().toArray(new Glob.Weather[0]);
	Pipe.Op[] wst = new Pipe.Op[wls.length];
	for(int i = 0; i < wls.length; i++)
	    wst[i] = wls[i].state();
	try {
	    basic(Glob.Weather.class, Pipe.Op.compose(wst));
	} catch(Loading l) {
	}
	Collection<RenderTree.Node> old =new ArrayList<>(rweather.keySet());
	for(Glob.Weather w : wls) {
	    if(w instanceof RenderTree.Node) {
		RenderTree.Node n = (RenderTree.Node)w;
		old.remove(n);
		if(rweather.get(n) == null) {
		    try {
			rweather.put(n, basic.add(n));
		    } catch(Loading l) {
		    }
		}
	    }
	}
	for(RenderTree.Node rem : old)
	    rweather.remove(rem).remove();
    }

    public RenderTree.Slot drawadd(RenderTree.Node extra) {
	return(basic.add(extra));
    }

    public Gob player() {
	return((plgob < 0) ? null : glob.oc.getgob(plgob));
    }
    
    /* cam: the player's own model is withheld while the eye is inside it (Camera.firstperson). The view holds
     * the hide, not the camera: a camera replaced by :cam is simply dropped, and its successor's answer on the
     * next tick is what gives the model back. */
    private Gob fphid = null;

    private void fpsync() {
	Gob pl = camera.firstperson() ? player() : null;
	if(pl == fphid)
	    return;
	if(fphid != null)
	    fphid.camvisible(true);
	if(pl != null)
	    pl.camvisible(false);
	fphid = pl;
    }

    public Coord3f getcc() {
	Gob pl = player();
	if(pl != null)
	    return(pl.getc());
	else
	    return(glob.map.getzp(cc));
    }

    public static class Clicklist implements RenderList<Rendered>, RenderList.Adapter {
	public static final Pipe.Op clickbasic = Pipe.Op.compose(new States.Depthtest(States.Depthtest.Test.LE),
								 new States.Facecull(),
								 Homo3D.state);
	private static final int MAXID = 0xffffff;
	private final RenderList.Adapter master;
	private final boolean doinst;
	private final ProxyPipe basic = new ProxyPipe();
	private final Map<Slot<? extends Rendered>, Clickslot> slots = new HashMap<>();
	private final Map<Integer, Clickslot> idmap = new HashMap<>();
	private DefPipe curbasic = null;
	private RenderList<Rendered> back;
	private DrawList draw;
	private InstanceList instancer;
	private int nextid = 1;

	public class Clickslot implements Slot<Rendered> {
	    public final Slot<? extends Rendered> bk;
	    public final int id;
	    final Pipe idp;
	    private GroupPipe state;

	    public Clickslot(Slot<? extends Rendered> bk, int id) {
		this.bk = bk;
		this.id = id;
		this.idp = new SinglePipe<>(FragID.id, new FragID.ID(id));
	    }

	    public Rendered obj() {
		return(bk.obj());
	    }

	    public GroupPipe state() {
		if(state == null)
		    state = new IDState(bk.state());
		return(state);
	    }

	    private class IDState implements GroupPipe {
		static final int idx_bas = 0, idx_idp = 1, idx_back = 2;
		final GroupPipe back;

		IDState(GroupPipe back) {
		    this.back = back;
		}

		public Pipe group(int idx) {
		    switch(idx) {
		    case idx_bas: return(basic);
		    case idx_idp: return(idp);
		    default: return(back.group(idx - idx_back));
		    }
		}

		public int gstate(int id) {
		    if(id == FragID.id.id)
			return(idx_idp);
		    if(State.Slot.byid(id).type == State.Slot.Type.GEOM) {
			int ret = back.gstate(id);
			if(ret >= 0)
			    return(ret + idx_back);
		    }
		    if((id < curbasic.mask.length) && curbasic.mask[id])
			return(idx_bas);
		    return(-1);
		}

		public int nstates() {
		    return(Math.max(Math.max(back.nstates(), curbasic.mask.length), FragID.id.id + 1));
		}
	    }
	}

	public Clicklist(RenderList.Adapter master, boolean doinst) {
	    this.master = master;
	    this.doinst = doinst;
	    asyncadd(this.master, Rendered.class);
	}

	public void add(Slot<? extends Rendered> slot) {
	    if(slot.state().get(Clickable.slot) == null)
		return;
	    int id;
	    while(idmap.get(id = nextid) != null) {
		if(++nextid > MAXID)
		    nextid = 1;
	    }
	    Clickslot ns = new Clickslot(slot, id);
	    if(back != null)
		back.add(ns);
	    if(((slots.put(slot, ns)) != null) || (idmap.put(id, ns) != null))
		throw(new AssertionError());
	}

	public void remove(Slot<? extends Rendered> slot) {
	    Clickslot cs = slots.remove(slot);
	    if(cs != null) {
		if(idmap.remove(cs.id) != cs)
		    throw(new AssertionError());
		if(back != null)
		    back.remove(cs);
	    }
	}

	public void update(Slot<? extends Rendered> slot) {
	    if(back != null) {
		Clickslot cs = slots.get(slot);
		if(cs != null) {
		    cs.state = null;
		    back.update(cs);
		}
	    }
	}

	public void update(Pipe group, int[] statemask) {
	    if(back != null)
		back.update(group, statemask);
	}

	public Locked lock() {
	    return(master.lock());
	}

	public Iterable<? extends Slot<?>> slots() {
	    return(slots.values());
	}

	/* Shouldn't have to care. */
	public <R> void add(RenderList<R> list, Class<? extends R> type) {}
	public void remove(RenderList<?> list) {}

	public void basic(Pipe.Op st) {
	    try(Locked lk = lock()) {
		DefPipe buf = new DefPipe();
		buf.prep(st);
		if(curbasic != null) {
		    if(curbasic.maskdiff(buf).length != 0)
			throw(new RuntimeException("changing clickbasic definition mask is not supported"));
		}
		int[] mask = basic.dupdate(buf);
		curbasic = buf;
		if(back != null)
		    back.update(basic, mask);
	    }
	}

	public Coord sz() {
	    return(basic.get(States.viewport).area.sz());
	}

	public void draw(Render out) {
	    if((draw == null) || !out.env().compatible(draw)) {
		if(draw != null)
		    dispose();
		draw = out.env().drawlist().desc("click-list: " + this);
		if(doinst) {
		    instancer = new InstanceList(this);
		    instancer.add(draw, Rendered.class);
		    instancer.asyncadd(this, Rendered.class);
		    back = instancer;
		} else {
		    draw.asyncadd(this, Rendered.class);
		    back = draw;
		}
	    }
	    try(Locked lk = lock()) {
		if(instancer != null)
		    instancer.commit(out);
		draw.draw(out);
	    }
	}

	public void get(Render out, Coord c, Consumer<ClickData> cb) {
	    if(!c.isect(Coord.z, this.sz()))
		Utils.defer(() -> cb.accept(null));
	    out.pget(basic, FragID.fragid, Area.sized(Coord.of(c.x, sz().y - c.y), new Coord(1, 1)), new VectorFormat(1, NumberFormat.SINT32), data -> {
		    int id = data.getInt(0);
		    if(id == 0) {
			cb.accept(null);
			return;
		    }
		    Clickslot cs = idmap.get(id);
		    if(cs == null) {
			cb.accept(null);
			return;
		    }
		    cb.accept(new ClickData(cs.bk.state().get(Clickable.slot), (RenderTree.Slot)cs.bk.cast(RenderTree.Node.class)));
		});
	}

	public void fuzzyget(Render out, Coord c, int rad, Consumer<ClickData> cb) {
	    Coord gc = Coord.of(c.x, sz().y - 1 - c.y);
	    Area area = new Area(gc.sub(rad, rad), gc.add(rad + 1, rad + 1)).overlap(Area.sized(Coord.z, this.sz()));
	    if(area == null)
		Utils.defer(() -> cb.accept(null));
	    out.pget(basic, FragID.fragid, area, new VectorFormat(1, NumberFormat.SINT32), data -> {
		    Clickslot cs;
		    {
			int id = data.getInt(area.ridx(gc) * 4);
			if((id != 0) && ((cs = idmap.get(id)) != null)) {
			    cb.accept(new ClickData(cs.bk.state().get(Clickable.slot), (RenderTree.Slot)cs.bk.cast(RenderTree.Node.class)));
			    return;
			}
		    }
		    int maxr = Integer.MAX_VALUE;
		    Map<Clickslot, Integer> score = new HashMap<>();
		    for(Coord fc : area) {
			int id = data.getInt(area.ridx(fc) * 4);
			if((id == 0) || ((cs = idmap.get(id)) == null))
			    continue;
			int r = (int)Math.round(fc.dist(gc) * 10);
			if(r < maxr) {
			    score.clear();
			    maxr = r;
			} else if(r > maxr) {
			    continue;
			}
			score.put(cs, score.getOrDefault(cs, 0) + 1);
		    }
		    int maxscore = 0;
		    cs = null;
		    for(Map.Entry<Clickslot, Integer> ent : score.entrySet()) {
			if((cs == null) || (ent.getValue() > maxscore)) {
			    maxscore = ent.getValue();
			    cs = ent.getKey();
			}
		    }
		    if(cs == null) {
			cb.accept(null);
			return;
		    }
		    cb.accept(new ClickData(cs.bk.state().get(Clickable.slot), (RenderTree.Slot)cs.bk.cast(RenderTree.Node.class)));
		});
	}

	public void dispose() {
	    if(instancer != null) {
		instancer.dispose();
		instancer = null;
	    }
	    if(draw != null) {
		draw.dispose();
		draw = null;
	    }
	    back = null;
	}

	public String stats() {
	    if(back == null)
		return("");
	    return(String.format("Tree %s, Inst %s, Draw %s, Map %d", master.stats(), (instancer == null) ? null : instancer.stats(), draw.stats(), idmap.size()));
	}
    }

    private final RenderTree clmaptree = new RenderTree();
    private final Clicklist clmaplist = new Clicklist(clmaptree, false);
    private final Clicklist clobjlist = new Clicklist(tree, true);
    private FragID<Texture.Image<Texture2D>> clickid;
    private ClickLocation<Texture.Image<Texture2D>> clickloc;
    private DepthBuffer<Texture.Image<Texture2D>> clickdepth;
    private Pipe.Op curclickbasic;
    private Pipe.Op clickbasic(Coord sz) {
	if((curclickbasic == null) || !clickid.image.tex.sz().equals(sz)) {
	    if(clickid != null) {
		clickid.image.tex.dispose();
		clickloc.image.tex.dispose();
		clickdepth.image.tex.dispose();
	    }
	    clickid = new FragID<>(new Texture2D(sz, DataBuffer.Usage.STATIC, new VectorFormat(1, NumberFormat.SINT32), null).image(0));
	    clickloc = new ClickLocation<>(new Texture2D(sz, DataBuffer.Usage.STATIC, new VectorFormat(2, NumberFormat.UNORM16), null).image(0));
	    clickdepth = new DepthBuffer<>(new Texture2D(sz, DataBuffer.Usage.STATIC, Texture.DEPTH, new VectorFormat(1, NumberFormat.FLOAT32), null).image(0));
	    curclickbasic = Pipe.Op.compose(Clicklist.clickbasic, clickid, clickdepth, new States.Viewport(Area.sized(Coord.z, sz)));
	}
	/* XXX: FrameInfo shouldn't be treated specially. Is a new
	 * Slot.Type in order, perhaps? */
	return(Pipe.Op.compose(curclickbasic, camera, conf.state().get(FrameInfo.slot)));
    }

    private void checkmapclick(Render out, Pipe.Op basic, Coord c, Consumer<Coord2d> gcb) {
	/* addon: an object that says it is a floor (io.brodgar.world.Floor) is ground too, where it is in front
	 * of the terrain. Taken here with the camera the pick is drawn with; with no such object, cb is gcb. */
	Consumer<Coord2d> cb = io.brodgar.world.Floor.pick(glob, () -> viewray(c), gcb);
	new Object() {
	    MapClick cut;
	    Coord2d pos;

	    {
		clmaplist.basic(Pipe.Op.compose(basic, clickloc));
		clmaplist.draw(out);
		if(clickdb) {
		    GOut.debugimage(out, clmaplist.basic, FragID.fragid, Area.sized(Coord.z, clmaplist.sz()), new VectorFormat(1, NumberFormat.SINT32),
				    img -> Debug.dumpimage(img, Debug.somedir("click1.png")));
		    GOut.debugimage(out, clmaplist.basic, ClickLocation.fragloc, Area.sized(Coord.z, clmaplist.sz()), new VectorFormat(3, NumberFormat.UNORM16),
				    img -> Debug.dumpimage(img, Debug.somedir("click2.png")));
		}
		clmaplist.get(out, c, cd -> {
			if(clickdb)
			    Debug.log.printf("map-id: %s\n", cd);
			if(cd != null)
			    this.cut = (MapClick)cd.ci;
			ckdone(1);
		    });
		out.pget(clmaplist.basic, ClickLocation.fragloc, Area.sized(Coord.of(c.x, clmaplist.sz().y - c.y), new Coord(1, 1)), new VectorFormat(2, NumberFormat.FLOAT32), data -> {
			pos = new Coord2d(data.getFloat(0), data.getFloat(4));
			if(clickdb)
			    Debug.log.printf("map-pos: %s\n", pos);
			ckdone(2);
		    });
	    }

	    int dfl = 0;
	    void ckdone(int fl) {
		synchronized(this) {
		    if((dfl |= fl) == 3) {
			if(cut == null) {
			    cb.accept(null);
			} else {
			    Coord2d wc = new Coord2d(cut.ul).add(pos.mul(new Coord2d(cut.sz))).mul(tilesz);
			    /* addon: a far cell has no map of its own; its tiles are the session's already. */
			    /* rts: (F7) the coordinate is derived from the CUT, so it comes out in the frame
			     * of whichever session's map that cut belongs to -- the scene translation above
			     * it does not touch this arithmetic at all. A cut from a merged member view is
			     * brought back into the anchor's frame here, once, so that everything downstream
			     * (an order, a move, a placement) goes on speaking one coordinate system. */
			    Coord2d off = (cut.map == null) ? null : io.brodgar.session.Sessions.offsetfor(cut.map);
			    if(off != null)
				wc = wc.sub(off);
			    cb.accept(wc);
			}
		    }
		}
	    }
	};
    }
    
    private static int gobclfuzz = 3;
    private void checkgobclick(Render out, Pipe.Op basic, Coord c, Consumer<ClickData> cb) {
	clobjlist.basic(basic);
	clobjlist.draw(out);
	if(clickdb) {
	    GOut.debugimage(out, clobjlist.basic, FragID.fragid, Area.sized(Coord.z, clobjlist.sz()), new VectorFormat(1, NumberFormat.SINT32),
			  img -> Debug.dumpimage(img, Debug.somedir("click3.png")));
	    Consumer<ClickData> ocb = cb;
	    cb = cl -> {
		Debug.log.printf("obj-id: %s\n", cl);
		ocb.accept(cl);
	    };
	}
	clobjlist.fuzzyget(out, c, gobclfuzz, cb);
    }
    
    public void delay(Delayed d) {
	synchronized(delayed) {
	    delayed.add(d);
	}
    }

    public void delay2(Delayed d) {
	synchronized(delayed2) {
	    delayed2.add(d);
	}
    }

    protected void undelay(Collection<Delayed> list, GOut g) {
	synchronized(list) {
	    for(Delayed d : list)
		d.run(g);
	    list.clear();
	}
    }

    static class PolText {
	Text text; double tm;
	PolText(Text text, double tm) {this.text = text; this.tm = tm;}
    }

    private static final Text.Furnace polownertf = new PUtils.BlurFurn(new Text.Foundry(Text.serif, 30).aa(true), 3, 1, Color.BLACK);
    private final Map<Integer, PolText> polowners = new HashMap<Integer, PolText>();

    public void setpoltext(int id, String text) {
	synchronized(polowners) {
	    polowners.put(id, new PolText(polownertf.render(text), Utils.rtime()));
	}
    }

    private void poldraw(GOut g) {
	if(polowners.isEmpty())
	    return;
	double now = Utils.rtime();
	synchronized(polowners) {
	    int y = (sz.y / 3) - (polowners.values().stream().map(t -> t.text.sz().y).reduce(0, (a, b) -> a + b + 10) / 2);
	    for(Iterator<PolText> i = polowners.values().iterator(); i.hasNext();) {
		PolText t = i.next();
		double poldt = now - t.tm;
		if(poldt < 6.0) {
		    int a;
		    if(poldt < 1.0)
			a = (int)(255 * poldt);
		    else if(poldt < 4.0)
			a = 255;
		    else
			a = (int)((255 * (2.0 - (poldt - 4.0))) / 2.0);
		    g.chcolor(255, 255, 255, a);
		    g.aimage(t.text.tex(), new Coord((sz.x - t.text.sz().x) / 2, y), 0.0, 0.0);
		    y += t.text.sz().y + 10;
		    g.chcolor();
		} else {
		    i.remove();
		}
	    }
	}
    }
    
    private void drawarrow(GOut g, double a) {
	Coord hsz = sz.div(2);
	double ca = -Coord.z.angle(hsz);
	Coord ac;
	if((a > ca) && (a < -ca)) {
	    ac = new Coord(sz.x, hsz.y - (int)(Math.tan(a) * hsz.x));
	} else if((a > -ca) && (a < Math.PI + ca)) {
	    ac = new Coord(hsz.x - (int)(Math.tan(a - Math.PI / 2) * hsz.y), 0);
	} else if((a > -Math.PI - ca) && (a < ca)) {
	    ac = new Coord(hsz.x + (int)(Math.tan(a + Math.PI / 2) * hsz.y), sz.y);
	} else {
	    ac = new Coord(0, hsz.y + (int)(Math.tan(a) * hsz.x));
	}
	Coord bc = ac.add(Coord.sc(a, -10));
	g.line(bc, bc.add(Coord.sc(a, -40)), 2);
	g.line(bc, bc.add(Coord.sc(a + Math.PI / 4, -10)), 2);
	g.line(bc, bc.add(Coord.sc(a - Math.PI / 4, -10)), 2);
    }

    public HomoCoord4f clipxf(Coord3f mc, boolean doclip) {
	HomoCoord4f ret = Homo3D.obj2clip(new Coord3f(mc.x, -mc.y, mc.z), basic.state());
	if(doclip && ret.clipped(HomoCoord4f.AX | HomoCoord4f.AY | HomoCoord4f.PZ)) {
	    Projection s_prj = basic.state().get(Homo3D.prj);
	    Matrix4f prj = (s_prj == null) ? Matrix4f.id : s_prj.fin(Matrix4f.id);
	    ret = HomoCoord4f.lineclip(HomoCoord4f.fromclip(prj, Coord3f.o), ret, HomoCoord4f.AX | HomoCoord4f.AY | HomoCoord4f.PZ);
	}
	return(ret);
    }

    public Coord3f screenxf(Coord3f mc) {
	return(clipxf(mc, false).toview(Area.sized(this.sz)));
    }

    public Coord3f screenxf(Coord2d mc) {
	Coord3f cc;
	try {
	    cc = getcc();
	} catch(Loading e) {
	    return(null);
	}
	return(screenxf(new Coord3f((float)mc.x, (float)mc.y, cc.z)));
    }

    public double screenangle(Coord2d mc, boolean clip) {
	Coord3f cc;
	try {
	    cc = getcc();
	} catch(Loading e) {
	    return(Double.NaN);
	}
	Coord3f mloc = new Coord3f((float)mc.x, -(float)mc.y, cc.z);
	float[] sloc = camera.proj.toclip(camera.view.fin(Matrix4f.id).mul4(mloc));
	if(clip) {
	    float w = sloc[3];
	    if((sloc[0] > -w) && (sloc[0] < w) && (sloc[1] > -w) && (sloc[1] < w))
		return(Double.NaN);
	}
	float a = ((float)sz.y) / ((float)sz.x);
	return(Math.atan2(sloc[1] * a, sloc[0]));
    }

    /* addon: 143.1 -- horizontal azimuth of a map point relative to the camera's facing, in eye space
     * (0 = ahead, + = right): the same as the game's own positional audio (ActAudio: atan2(pos.x, -pos.z)),
     * and continuous in every camera, unlike screenangle which flips for points behind the camera plane.
     * What a voice link's spatial vectors are built from (io.brodgar.addon.VoiceApi), once a frame. */
    public double spatialAzimuth(Coord2d mc) {
	Coord3f cc;
	try {
	    cc = getcc();
	} catch(Loading e) {
	    return(Double.NaN);
	}
	Coord3f eye = camera.view.fin(Matrix4f.id).mul4(new Coord3f((float)mc.x, -(float)mc.y, cc.z));
	return(Math.atan2(eye.x, -eye.z));
    }

    // addon: 044.3 — the camera's view matrix (render space -> eye space). A camera-facing world quad
    // (hafen.virtual():*():facing("camera")) is turned in Gob.Placer.getr, which runs on the render tree's
    // per-frame placement tick and has no Pipe to read the camera from; Camera.view is protected and this
    // is the only thing outside the client that needs it. Null before a camera exists.
    public Matrix4f camview() {
	Camera c = this.camera;
	return((c == null) ? null : c.view.fin(Matrix4f.id));
    }

    private void partydraw(GOut g) {
	for(Party.Member m : ui.sess.glob.party.memb.values()) {
	    if(m.gobid == this.plgob)
		continue;
	    Coord2d mc = m.getc();
	    if(mc == null)
		continue;
	    double a = screenangle(mc, true);
	    if(Double.isNaN(a))
		continue;
	    g.chcolor(m.col);
	    drawarrow(g, a);
	}
	g.chcolor();
    }

    protected void maindraw(Render out) {
	drawsmap(out);
	// addon: the "scene" named pass (spec 019, task 019.6) -- PView.maindraw dispatches the 3D draw list,
	// i.e. the world itself. The rest of PView.draw (the framebuffer resolve, the 2D overlay list) is not
	// in it: this pass is the scene, and naming a boundary is only worth a GL timestamp query when the
	// boundary means something.
	io.brodgar.prof.Passes.begin(out, io.brodgar.prof.Passes.SCENE);
	try {
	    super.maindraw(out);
	} finally {
	    io.brodgar.prof.Passes.end(out, io.brodgar.prof.Passes.SCENE);
	}
    }

    private Loading camload = null, lastload = null;
    public void draw(GOut g) {
	Loader.Future<Plob> placing = this.placing;
	if((placing != null) && placing.done()) {
	    /* fix: gtick under the gob's OWN monitor, which is what OCache.gtick holds for every gob it
	     * ticks. Gob.gtick walks `ols`, and Gob.defer runs the deferred half of addol and of
	     * Overlay.remove on a loader thread holding exactly that monitor -- so an unguarded gtick here
	     * iterates a list another thread is adding to, and throws ConcurrentModificationException
	     * mid-frame. Upstream guarded the ctick half of this same pair (see tick()), not this one. */
	    Plob ob = placing.get();
	    synchronized(ob) {
		ob.gtick(g.out);
	    }
	}
	// addon: gtick the client-only ghost gobs (hafen.virtual()) — not in OCache, like the Plob above,
	//        and under each ghost's own monitor for the same reason the Plob is. Across the pool with a
	//        Render of each worker's own, exactly as OCache.gtick does the server's: an addon may hold
	//        thousands, and one after another on this thread they were a slice of every frame.
	cgtick(g.out);
	glob.map.sendreqs();
	if((olftimer != 0) && (olftimer < Utils.rtime()))
	    unflashol();
	try {
	    ensureenv(g);   // addon: (terrain loading) on the black frames too -- see PView.ensureenv
	    if(camload != null) {
		/* addon: (terrain loading) the lighting too: its first compile loads the light-grid classes
		 * and generates their shaders, and a light state set AFTER the terrain's slots recompiles every
		 * one of them -- 210-420 ms measured on the first drawn frame. Set here, on a frame that draws
		 * nothing (the projection is identity until the camera has ground, and lights() recomputes
		 * every frame anyway), the slots added meanwhile compile against it once. */
		lights();
		throw(new Loading(camload));
	    }
	    undelay(delayed, g);
	    super.draw(g);
	    undelay(delayed2, g);
	    poldraw(g);
	    partydraw(g);
	    /* rts: nothing of the multi-session layer's is drawn here any more. Which character is on screen
	     * and where the others are standing is drawn by the ADDON layer, over this very widget, so what
	     * the marker looks like -- and whether there is one at all -- is the user's file to edit. */
	    glob.map.reqarea(cc.floor(tilesz).sub(MCache.cutsz.mul(view + 1)),
			     cc.floor(tilesz).add(MCache.cutsz.mul(view + 1)));
	} catch(Loading e) {
	    e.boostprio(6);
	    lastload = e;
	    String text = e.getMessage();
	    if(text == null)
		text = "Loading...";
	    g.chcolor(Color.BLACK);
	    g.frect(Coord.z, sz);
	    g.chcolor(Color.WHITE);
	    g.atext(text, sz.div(2), 0.5, 0.5);
	}
    }
    
    private double initload = -2;
    private boolean initdraw = false;
    private void checkload() {
	if(initload == -1)
	    return;
	double now = Utils.rtime();
	if(initload == -2) {
	    delay2(g -> initdraw = true);
	    initload = now;
	}
	if((terrain.loading() == null) && (gobs.loading() == null) && initdraw) {
	    initload(now - initload);
	    initload = -1;
	}
    }

    protected void initload(double time) {
	wdgmsg("initload", time);
    }

    /* addon: what the camera's state standing in `basic` was made of -- see tick(). */
    private Pipe.Op camstate = null;
    private haven.render.Camera camview = null;
    private Projection camproj = null;

    public void tick(double dt) {
	super.tick(dt);
	if(dormant) {
	    /* rts: what a dormant view still owes its session (F0, specs/rts/plan.md). draw() is where a
	     * live view asks the server for the ground around it -- sendreqs() at the top, reqarea() at
	     * the bottom -- so a view that is never drawn would never request a single grid, and both
	     * F1's cross-session offset and any order that needs a destination rest on the member having
	     * loaded the ground it is standing on. Everything below this line builds a picture, and a
	     * member makes none: no camera, no shadow map, no weather, no click-map. */
	    /* reqarea() calls getcut() once per cut of the rectangle -- eighty-odd calls -- and this ran
	     * every frame, per dormant session. The server answers on its own schedule and sendreqs()
	     * already rate-limits each grid to one request a second, so asking sixty times a second was
	     * only ever costing us. */
	    double now = Utils.rtime();
	    if((now - lastreq) < 0.25)
		return;
	    lastreq = now;
	    glob.map.sendreqs();
	    try {
		Coord tc = new Coord2d(getcc()).floor(tilesz);
		glob.map.reqarea(tc.sub(MCache.cutsz.mul(view + 2)), tc.add(MCache.cutsz.mul(view + 2)));
	    } catch(Loading e) {
		/* No player yet, or no ground under them: there is nothing to centre a request on. */
	    }
	    return;
	}
	checkload();
	camload = null;
	try {
	    if((shake = shake * Math.pow(100, -dt)) < 0.01)
		shake = 0;
	    camoff.x = (float)((Math.random() - 0.5) * shake);
	    camoff.y = (float)((Math.random() - 0.5) * shake);
	    camoff.z = (float)((Math.random() - 0.5) * shake);
	    camera.tick(dt);
	    fpsync();
	} catch(Loading e) {
	    /* addon: (terrain loading) URGENT, not 5: nothing is drawn until the camera has its ground, so
	     * the cut under it goes before the other forty-eight and gets the worker Defer keeps for it. */
	    e.boostprio(Defer.URGENT);
	    camload = e;
	}
	/* addon: the camera's state is its view and projection as they stand, set again whenever either moves.
	 * basic() applies a state again only when it differs from the one standing, and the camera is the same
	 * object every tick: upstream's picture followed the camera only because lights() set a new light state
	 * every frame, which applied everything standing again. lights() keeps its state while nothing it was
	 * compiled from moves, so the camera, set as itself, froze on screen -- moving only when the sun turned --
	 * while the clicks read the camera as it is. */
	if((camstate == null) || !Utils.eq(camera.view, camview) || !Utils.eq(camera.proj, camproj)) {
	    camview = camera.view;
	    camproj = camera.proj;
	    basic(Camera.class, camstate = Pipe.Op.compose(camproj, camview));
	}
	amblight();
	updsmap(amblight);
	updweather();
	io.brodgar.ambience.Ambience.tick(this, glob, dt);   // addon: ambience -- the weather drawn our way
	synchronized(glob.map) {
	    terrain.tick();
	    // addon: (117.2) the scene against the OCache, both ways. The drawn path only: a dormant view
	    //        returned above, and it has no scene to reconcile.
	    gobs.tick();
	    sessiontick();   // rts: (F7) the members' ground and objects, merged into this scene
	    oltick();
	    if(gridlines != null)
		gridlines.tick();
	    clickmap.tick();
	}
	/* 068: read the ground the character remembers out of the map database, and draw it. AFTER the
	 * live terrain and outside its lock: the recalled raster yields every cut the live terrain has in the
	 * scene, so it wants this frame's cuts rather than the last one's -- and takes over, in this same
	 * frame, a cut the live terrain has just let go -- and nothing it touches is behind that monitor. */
	recalltick();
	Loader.Future<Plob> placing = this.placing;
	if((placing != null) && placing.done()) {
	    Plob ob = placing.get();
	    synchronized(ob) {
		ob.ctick(dt);
	    }
	}
	// addon: ctick the client-only ghost gobs (hafen.virtual()) — not in OCache, like the Plob above;
	//        across the pool as OCache.ctick does the server's (see cgtick).
	Consumer<Gob> task = gob -> {
	    try {
		synchronized(gob) {
		    gob.ctick(dt);
		}
	    } catch(RuntimeException e) {
		/* isolate one ghost's error from the frame (Loading etc.) */
	    }
	};
	if(!Config.par.get())
	    clientGobs.forEach(task);
	else
	    clientGobs.parallelStream().forEach(task);
    }

    // addon: OCache.gtick's shape over the client-only gobs, one ghost's error isolated from the frame.
    private void cgtick(Render g) {
	if(!Config.par.get()) {
	    for(Gob gob : clientGobs) {
		try {
		    synchronized(gob) {
			gob.gtick(g);
		    }
		} catch(RuntimeException e) {
		}
	    }
	    return;
	}
	Collection<Render> subs = new ArrayList<>();
	ThreadLocal<Render> subv = new ThreadLocal<>();
	try {
	    clientGobs.parallelStream().forEach(gob -> {
		    Render sub = subv.get();
		    if(sub == null) {
			sub = g.env().render();
			synchronized(subs) {
			    subs.add(sub);
			}
			subv.set(sub);
		    }
		    try {
			synchronized(gob) {
			    gob.gtick(sub);
			}
		    } catch(RuntimeException e) {
		    }
		});
	} finally {
	    subv.remove();	/* perf: see OCache.gtick */
	}
	for(Render sub : subs)
	    g.submit(sub);
    }

    public void resize(Coord sz) {
	super.resize(sz);
	camera.resized();
    }

    public static interface PlobAdjust {
	public void adjust(Plob plob, Coord pc, Coord2d mc, int modflags);
	public default boolean rotate(Plob plob, MouseWheelEvent data, int modflags) {return(rotate(plob, data.a, modflags));}
	@Deprecated public default boolean rotate(Plob plob, int amount, int modflags) {return(false);}
    }

    // addon: shared placement-snap math (spec 16-virtual-entities §4.1, D-033) — factored verbatim out of
    //        StdPlace.adjust so the hafen.virtual():ghost() gizmo (hafen.map.snapPlace) snaps client ghosts through the
    //        EXACT same code the client uses to place a building, honouring the live :placegrid setting with no
    //        drift. modflags = UI.MOD_* bits; SHIFT selects the sub-tile placegrid, otherwise the tile centre.
    //        Pure + static (no MapView instance needed), so the bridge can reuse it directly.
    public static Coord2d placeSnap(Coord2d mc, int modflags) {
	if((modflags & UI.MOD_SHIFT) == 0)
	    return(mc.floor(tilesz).mul(tilesz).add(tilesz.div(2)));      // no SHIFT -> tile centre
	else if(plobpgran > 0)
	    return(mc.div(tilesz).mul(plobpgran).roundf().div(plobpgran).mul(tilesz));  // SHIFT -> sub-tile placegrid
	else
	    return(mc);                                                  // SHIFT + placegrid 0 -> free
    }

    public static class StdPlace implements PlobAdjust {
	boolean freerot = false;

	public void adjust(Plob plob, Coord pc, Coord2d mc, int modflags) {
	    Coord2d nc = placeSnap(mc, modflags);   // addon: was inline; shared with the ghost gizmo (see MapView.placeSnap)
	    Gob pl = plob.mv().player();
	    if((pl != null) && !freerot)
		plob.move(nc, Math.round(plob.rc.angle(pl.rc) / (Math.PI / 2)) * (Math.PI / 2));
	    else
		plob.move(nc);
	}

	public boolean rotate(Plob plob, MouseWheelEvent data, int modflags) {
	    if((modflags & (UI.MOD_CTRL | UI.MOD_SHIFT)) == 0)
		return(false);
	    freerot = true;
	    double na;
	    if((modflags & UI.MOD_SHIFT) == 0)
		na = (Math.PI / 4) * (Math.round(plob.a / (Math.PI / 4)) + data.a);
	    else
		na = plob.a + data.s * Math.PI / plobagran;
	    na = Utils.cangle(na);
	    plob.move(na);
	    return(true);
	}
    }

    public class Plob extends Gob {
	public PlobAdjust adjust = new StdPlace();
	Coord lastmc = null;
	RenderTree.Slot slot;

	private Plob(Indir<Resource> res, Message sdt) {
	    super(MapView.this.glob, Coord2d.of(getcc()));
	    setattr(new ResDrawable(this, res, sdt));
	}

	public MapView mv() {return(MapView.this);}

	public void move(Coord2d c, double a) {
	    super.move(c, a);
	    io.brodgar.world.Floor.stand(this);   // addon: at the height of the floor it is over, if any
	    updated();
	}

	public void move(Coord2d c) {
	    move(c, this.a);
	}

	public void move(double a) {
	    move(this.rc, a);
	}

	void place() {
	    if(ui.mc.isect(rootpos(), sz))
		new Adjust(ui.mc.sub(rootpos()), 0).run();
	    this.slot = basic.add(this.placed);
	}

	private class Adjust extends Maptest {
	    int modflags;
	    
	    Adjust(Coord c, int modflags) {
		super(c);
		this.modflags = modflags;
	    }
	    
	    public void hit(Coord pc, Coord2d mc) {
		adjust.adjust(Plob.this, pc, mc, modflags);
		lastmc = pc;
	    }
	}

	public String toString() {
	    return("#<plob>");
	}
    }

    // addon: the placement ghost currently on the pointer, or null when nothing is being placed. The
    //        Plob is not in OCache -- it is this field and nothing else -- so `io.brodgar.addon` has no
    //        other way to read what the server put on the cursor. Same guard the ctick and gtick passes
    //        above use: `done()` before `get()`, since the Plob is built on the Loader and the future is
    //        pending until its resource resolves.
    public Plob addonPlacing() {
	Loader.Future<Plob> placing = this.placing;
	if((placing == null) || !placing.done())
	    return(null);
	try {
	    return(placing.get());
	} catch(RuntimeException e) {
	    return(null);
	}
    }

    // addon: V1 virtual entities (hafen.virtual()) — CLIENT-ONLY Gobs in the 3D `basic` scene. addClientGob
    //        does the exact operation Plob.place() does (`basic.add(placed)`), but `basic` (PView) and
    //        Gob.placed live in package `haven`, so this centralizes the scene mutation behind one public
    //        seam for `io.brodgar.addon` (spec 16 §6, option A — smallest, clearest, mirrors Plob). A ghost
    //        has NO server id (Gob id -1 ⇒ virtual), so it is invisible to OCache/reads/server (N1/N2). It
    //        is therefore ALSO not in OCache's tick/draw loop — so, exactly like the placement Plob (ctick'd
    //        in tick(), gtick'd in draw()), MapView must ctick/gtick these gobs itself or the sprite never
    //        prepares/animates and nothing renders. clientGobs holds them for that; the per-gob work is
    //        error-isolated so one bad ghost never breaks the frame. Thread-safe: RenderTree slot add/remove
    //        take the tree lock and the list is copy-on-write, so the bridge may add from a loader thread
    //        (deferred resource-resolving create, like Plob) and remove from the UI thread.
    private final java.util.Collection<Gob> clientGobs = new java.util.concurrent.CopyOnWriteArrayList<Gob>();

    public RenderTree.Slot addClientGob(Gob gob) {
	RenderTree.Slot slot = basic.add(gob.placed);
	clientGobs.add(gob);
	return(slot);
    }
    public void removeClientGob(Gob gob, RenderTree.Slot slot) {
	if(gob != null)
	    clientGobs.remove(gob);
	if(slot != null) {
	    try {
		slot.remove();
	    } catch(RenderTree.SlotRemoved e) {
		/* already gone (e.g. the scene was torn down by a relog) — teardown is idempotent */
	    }
	}
    }

    // addon: 044.9 — is the GROUND under this world point being drawn right now? A client-only gob is in no
    //        OCache, so nothing removes it when the ground it stands on goes; the addon layer asks this
    //        instead, and hides a free entity whose ground is not there. The terrain's own per-cut map IS
    //        the answer — a cut is in it exactly while its mesh is in the scene — so there is no second rule
    //        to keep in step with what the player can actually see. UI thread (the cut map is mutated by
    //        MapRaster.Grid.tick, which taps groundChanged() at both of its mutation points).
    public boolean grounddrawn(Coord2d rc) {
	Terrain t = this.terrain;
	if((t == null) || (rc == null))
	    return(true);			/* no terrain to contradict it */
	return(t.main.cuts.containsKey(rc.floor(tilesz).div(MCache.cutsz)));
    }

    // addon: the remembered ground under this world point -- the view distance's own cache, when it is in
    //        the scene and has read that grid -- or null. Past the live ground a free hafen.virtual() entity
    //        stands on this: VirtualApi asks it after grounddrawn(), and GhostGob takes its heights from it.
    //        Any thread: loadedGrid takes the cache's own monitor.
    public MCache recallground(Coord2d rc) {
	io.brodgar.session.Recall r = this.recall;
	if((r == null) || (s_recall == null) || (rc == null))
	    return(null);
	return((AddonWidgets.loadedGrid(r.map, rc.floor(tilesz).div(MCache.cmaps)) != null) ? r.map : null);
    }

    // addon: the remembered ground's own cache while it is in the scene, or null -- the map recallground
    //        answers from, for a caller that asks about many points and keeps what it found.
    public MCache recallmap() {
	io.brodgar.session.Recall r = this.recall;
	return(((r == null) || (s_recall == null)) ? null : r.map);
    }

    // addon: (120.1) the remembered ground's four numbers, so that what it holds and what it draws are
    //        readable from outside: `:recall` prints them and hafen.client():profiling():render() answers
    //        them, with profiling disarmed like every other counter in that table. Three are GAUGES --
    //        what is held, drawn and wanted right now -- and grids read is CUMULATIVE since the source was
    //        built. Zero before the source exists is a count and not an absence: nothing has been held,
    //        read, drawn or wanted yet. UI thread: the cut map is the one MapRaster.Grid.tick mutates.
    public int recallgridsheld() {
	io.brodgar.session.Recall r = this.recall;
	return((r == null) ? 0 : r.map.numgrids());
    }

    public int recallgridsread() {
	io.brodgar.session.Recall r = this.recall;
	return((r == null) ? 0 : r.gridsread());
    }

    public int recallcutsdrawn() {
	RecallTerrain t = this.recallterrain;
	return((t == null) ? 0 : t.ndrawn());   // addon: of what it holds, what it draws
    }

    public int recallcutswanted() {
	RecallTerrain t = this.recallterrain;
	return((t == null) ? 0 : t.nwanted());
    }

    private Collection<String> olflash = null;
    private double olftimer;

    private void unflashol() {
	if(olflash != null) {
	    olflash.forEach(this::disol);
	}
	olflash = null;
	olftimer = 0;
    }

    private void flashol(Collection<String> ols, double tm) {
	unflashol();
	ols.forEach(this::enol);
	olflash = ols;
	olftimer = Utils.rtime() + tm;
    }

    public void uimsg(String msg, Object... args) {
	if(msg == "place") {
	    Loader.Future<Plob> placing = this.placing;
	    if(placing != null) {
		if(!placing.cancel()) {
		    Plob ob = placing.get();
		    synchronized(ob) {
			ob.slot.remove();
			ob.removed();
		    }
		}
		this.placing = null;
	    }
	    int a = 0;
	    Indir<Resource> res = ui.sess.getresv(args[a++]);
	    Message sdt;
	    if((args.length > a) && (args[a] instanceof byte[]))
		sdt = new MessageBuf((byte[])args[a++]);
	    else
		sdt = Message.nil;
	    int oa = a;
	    this.placing = glob.loader.defer(new Supplier<Plob>() {
		    int a = oa;
		    Plob ret = null;
		    public Plob get() {
			if(ret == null)
			    ret = new Plob(res, new MessageBuf(sdt));
			while(a < args.length) {
			    int a2 = a;
			    Indir<Resource> ores = ui.sess.getresv(args[a2++]);
			    Message odt;
			    if((args.length > a2) && (args[a2] instanceof byte[]))
				odt = new MessageBuf((byte[])args[a2++]);
			    else
				odt = Message.nil;
			    ret.addol(ores, odt);
			    a = a2;
			}
			ret.place();
			return(ret);
		    }
		});
	} else if(msg == "unplace") {
	    Loader.Future<Plob> placing = this.placing;
	    if(placing != null) {
		if(!placing.cancel()) {
		    Plob ob = placing.get();
		    synchronized(ob) {
			ob.slot.remove();
			ob.removed();
		    }
		}
		this.placing = null;
	    }
	} else if(msg == "move") {
	    cc = ((Coord)args[0]).mul(posres);
	} else if(msg == "plob") {
	    if(args[0] == null)
		plgob = -1;
	    else
		plgob = Utils.uiv(args[0]);
	} else if(msg == "flashol2") {
	    Collection<String> ols = new LinkedList<>();
	    double tm = Utils.dv(args[0]) / 100.0;
	    for(int a = 1; a < args.length; a++)
		ols.add((String)args[a]);
	    flashol(ols, tm);
	} else if(msg == "sel") {
	    boolean sel = Utils.bv(args[0]);
	    synchronized(this) {
		if(selection != null) {
		    selection.destroy();
		    selection = null;
		}
		if(sel) {
		    Coord max = (args.length > 1) ? (Coord)args[1] : null;
		    selection = new Selector(max);
		}
	    }
	} else if(msg == "shake") {
	    shake += Utils.dv(args[0]);
	} else {
	    super.uimsg(msg, args);
	}
    }

    public abstract class Maptest {
	private final Coord pc;

	public Maptest(Coord c) {
	    this.pc = c;
	}

	public void run() {
	    Environment env = ui.env;
	    Render out = env.render();
	    Pipe.Op basic = clickbasic(MapView.this.sz);
	    Pipe bstate = new BufPipe().prep(basic);
	    out.clear(bstate, FragID.fragid, FColor.BLACK);
	    out.clear(bstate, 1.0);
	    checkmapclick(out, basic, pc, mc -> {
		    synchronized(ui) {
			if(mc != null)
			    hit(pc, mc);
			else
			    nohit(pc);
		    }
		});
	    env.submit(out);
	}

	protected abstract void hit(Coord pc, Coord2d mc);
	protected void nohit(Coord pc) {}
    }

    public abstract class Hittest {
	private final Coord pc;
	private Coord2d mapcl;
	private ClickData objcl;
	private int dfl = 0;
	
	public Hittest(Coord c) {
	    pc = c;
	}
	
	public void run() {
	    Environment env = ui.env;
	    Render out = env.render();
	    Pipe.Op basic = clickbasic(MapView.this.sz);
	    Pipe bstate = new BufPipe().prep(basic);
	    out.clear(bstate, FragID.fragid, FColor.BLACK);
	    out.clear(bstate, 1.0);
	    checkmapclick(out, basic, pc, mc -> {mapcl = mc; ckdone(1);});
	    out.clear(bstate, FragID.fragid, FColor.BLACK);
	    checkgobclick(out, basic, pc, cl -> {objcl = cl; ckdone(2);});
	    env.submit(out);
	}

	private void ckdone(int fl) {
	    boolean done = false;
	    synchronized(this) {
		    if((dfl |= fl) == 3)
			done = true;
	    }
	    if(done) {
		synchronized(ui) {
		    if(mapcl != null) {
			if(objcl == null)
			    hit(pc, mapcl, null);
			else
			    hit(pc, mapcl, objcl);
		    } else {
			nohit(pc, objcl);   // addon: with what the object pick found there, which upstream drops
		    }
		}
	    }
	}
	
	protected abstract void hit(Coord pc, Coord2d mc, ClickData inf);
	protected void nohit(Coord pc) {}
	/* addon: the pick found no ground under `pc`; `inf` is the object it found there anyway, or null.
	 * Upstream hears nohit(pc) alone, and so does every subclass that does not override this one. */
	protected void nohit(Coord pc, ClickData inf) {nohit(pc);}
    }

    private class Click extends Hittest {
	int clickb;
	/* addon: where the pointer's ray meets the character's level, taken at the press on the UI thread --
	 * the camera the pick is drawn with -- because the pick answers frames later on the callback thread. */
	private final Coord2d gl;

	private Click(Coord c, int b) {
	    super(c);
	    clickb = b;
	    gl = groundless(c);
	}

	protected void hit(Coord pc, Coord2d mc, ClickData inf) {
	    clickhit(pc, mc, inf, clickb);
	}

	/* addon: no ground under the pointer. An object the pick found there anyway is what was clicked, at
	 * its own place, as the minimap clicks one (MiniMap.mvclick). With nothing at all -- ground never
	 * explored, past what the record holds -- the click goes to the ground where the pointer's ray meets
	 * the level of the character's own ground, and the server walks the character there. */
	protected void nohit(Coord pc, ClickData inf) {
	    if(inf != null) {
		Gob g = clickedgob(inf);
		Coord2d at = (g == null) ? null : g.rc;
		if(at != null)
		    clickhit(pc, at, inf, clickb);
		return;
	    }
	    if(gl != null)
		clickhit(pc, gl, null, clickb);
	}
    }

    /* addon: the ends of the pointer's ray at `pc` (map-view pixels), on the near and the far plane, in the
     * scene's coords, whose y runs the other way from the map's; null with a view that has no inverse. */
    private Coord3f[] viewray(Coord pc) {
	Pipe st = basic.state();
	Matrix4f inv = Homo3D.prjxf(st).mul(Homo3D.camxf(st)).mul(Homo3D.locxf(st)).invert();
	if(inv == null)
	    return(null);
	float nx = ((pc.x * 2f) / sz.x) - 1f, ny = 1f - ((pc.y * 2f) / sz.y);
	Coord3f a = inv.mul4(HomoCoord4f.of(nx, ny, -1f, 1f)).pdiv();
	Coord3f b = inv.mul4(HomoCoord4f.of(nx, ny, 1f, 1f)).pdiv();
	return(new Coord3f[] {a, b});
    }

    /* addon: where the pointer's ray at `pc` (map-view pixels) comes down to the horizontal plane at the
     * character's height, in map coords; null with no character, a ray that does not come down to it,
     * or a meeting past the far plane. The pick pass answers for every drawn surface; this is only for
     * where none is. */
    Coord2d groundless(Coord pc) {
	float pz;
	try {
	    pz = getcc().z;
	} catch(Loading e) {
	    return(null);
	}
	Coord3f[] ray = viewray(pc);
	if(ray == null)
	    return(null);
	Coord3f a = ray[0], b = ray[1];
	float dz = b.z - a.z;
	if(Math.abs(dz) < 1e-6f)
	    return(null);
	float t = (pz - a.z) / dz;
	if(!((t >= 0) && (t <= 1)))   // also a non-finite view's NaN
	    return(null);
	float x = a.x + ((b.x - a.x) * t), y = a.y + ((b.y - a.y) * t);
	/* A view that is no number would otherwise be sent as a click on (0, 0). */
	if(!(Float.isFinite(x) && Float.isFinite(y)))
	    return(null);
	/* The scene's y runs the other way from the map's (clipxf). */
	return(new Coord2d(x, -y));
    }

    /* rts: what an ordinary left click does, said apart from the pick pass that resolved it, because
     * ClickOrder below reaches the same conclusion by a different road: a click that landed on a gob was
     * never an order and has to be dispatched exactly as this one is -- through this very code, not
     * through an imitation of it. */
    private void clickhit(Coord pc, Coord2d mc, ClickData inf, int clickb) {
	// addon: V2 virtual entities (hafen.virtual()) — a click that resolved to a CLICKABLE client ghost is
	//        dispatched to the addon and CONSUMED here, BEFORE wdgmsg (the same choke point the voice
	//        feature hooks below): the ghost is a virtual Gob with no server id, so a "click" send would be
	//        bogus, and client-only detection means no server contact ⇒ this stays SAFE-tier (D-032). Fast
	//        path: only a virtual gob can be a client ghost (real gobs are non-virtual), so nothing is asked
	//        of the addon layer for ordinary clicks; a non-clickable ghost carries no GobClick and never
	//        wins the pick, so normal game clicks fall straight through it.
	Gob cg = clickedgob(inf);
	if((cg != null) && cg.virtual && io.brodgar.addon.AddonManager.onGhostClick(cg, clickb, mc))
	    return;
	if(inf == null) io.brodgar.addon.AddonManager.voiceMove(MapView.this, mc);   // addon: 143.1 -- a ground click is a move intent, reported to every voice link of this view
	io.brodgar.addon.AddonManager.noteClick(cg, ui.lcc);   // addon: 047.3 -> hafen.flowermenu():gob(). The server's "sm" carries no gob, so the client correlates it here, keyed on the press point (ui.lcc) the menu will place itself at.
	Object[] args = {pc, mc.floor(posres), clickb, ui.modflags()};
	if(inf != null)
	    args = Utils.extend(args, inf.clickargs());
	/* addon: (105) hand the OBJECT over, not the wire's number. The id inside args is a sign-truncated
	 * int32 while a gob id is a uint32, so an addon comparing it against gob:id() is right for half the
	 * id space and wrong for the other half. It is held only for the length of this dispatch. */
	io.brodgar.addon.AddonManager.clickgob(ui, (cg == null) ? -1 : cg.id);
	try {
	    wdgmsg("click", args);
	} finally {
	    io.brodgar.addon.AddonManager.clickgob(ui, -1);
	}
    }
    
    /* rts: (F3, specs/rts/plan.md) a move order's destination, resolved by the client's OWN pick pass
     * -- the same machinery a real click uses, so an order lands exactly where a click would have.
     * It sends nothing itself: it hands the resolved point to the RTS controller, which decides who
     * receives it. What the pick found under the cursor decides WHETHER there is an order at all: the
     * selection is only ever told to walk, and a gob is somebody to interact with, which is the drawn
     * character's own business and travels no further. */
    public class ClickOrder extends Hittest {
	private final int clickb, mods;

	public ClickOrder(Coord c, int b, int mods) {
	    super(c);
	    this.clickb = b;
	    this.mods = mods;
	}

	protected void hit(Coord pc, Coord2d mc, ClickData inf) {
	    if(inf != null) {
		/* It landed on something, so it was never an order -- and the press was swallowed before
		 * the pick could say so, which is why it is given back here rather than in mousedown. The
		 * ordinary click it always was, down the very path it always took: one press is still one
		 * pick pass and one message, just decided a frame later. */
		clickhit(pc, mc, inf, clickb);
		return;
	    }
	    io.brodgar.session.Control.hit(mc, mods);
	}
    }

    public void grab(Grabber grab) {
	this.grab = grab;
    }
    
    public void release(Grabber grab) {
	if(this.grab == grab)
	    this.grab = null;
    }
    
    private UI.Grab camdrag = null;

    /* rts: a camera drag is a gesture over ONE camera object. Camera.click is what hands the camera the
     * screen point every later drag is measured from, and that point is the whole state the gesture has --
     * so the drag ENDS wherever the camera it was started on stops being this view's camera. Two places do
     * that: setcam swaps the object outright, and losing the screen hands this camera another session's
     * state through Camera.restate, which drops exactly that point (it is a PLACE, and places do not cross
     * sessions) -- and takes the mouse away with it, so the release that would have ended the drag lands on
     * the view that took the screen instead.
     *
     * Left standing, the grab outlives the point it was measured from: MouseMoveEvent is broadcast to every
     * visible widget with no rect test, so the very next mouse move anywhere on screen drags a camera no
     * click ever gave a starting point, and the UI thread dies on it. */
    private void endcamdrag() {
	if(camdrag != null) {
	    camera.release();
	    camdrag.remove();
	    camdrag = null;
	}
    }

    public boolean mousedown(MouseDownEvent ev) {
	// addon: 044.4 spatial UI (hafen.virtual():widget()) — a widget standing in the world takes the pointer here,
	//        before anything of the map view's own, exactly as a window on the flat UI takes it before the map
	//        view ever sees it. The test is the standing quad's own projected corners, so it answers inside
	//        THIS event rather than a frame later like the pick pass — which is what lets the press, the drag
	//        and the release be one gesture. A point on no panel returns false and everything below is
	//        untouched, so a click that misses still reaches the world beneath it. (Also before setfocus: the
	//        keyboard belongs to the panel that was clicked, not to the map view behind it.)
	if((camdrag == null)
	   && io.brodgar.addon.AddonManager.onSurfaceMouseDown(this, ev))
	    return(true);
	parent.setfocus(this);
	Loader.Future<Plob> placing_l = this.placing;
	if(ev.b == 2) {
	    if((camdrag == null) && camera.click(ev.c)) {
		camdrag = ui.grabmouse(this);
	    }
	} else if((placing_l != null) && placing_l.done()) {
	    Plob placing = placing_l.get();
	    if(placing.lastmc != null)
		wdgmsg("place", placing.rc.floor(posres), (int)Math.round(placing.a * 32768 / Math.PI), ev.b, ui.modflags());
	} else if((grab != null) && grab.mmousedown(ev.c, ev.b)) {
	} else if(io.brodgar.session.Control.mousedown(this, ev)) {   // rts: (F3) an alt-click that lands ON one of our characters is a selection, and a click with units selected is an order -- everything else, alt-click on the ground included, falls through to Click below unchanged
	} else if(io.brodgar.addon.AddonManager.onPatchClick(this, ev.c, ev.b)) {
	    // addon: (118.3) a press inside a CLICKABLE patch (hafen.virtual():patch()) is that addon's. A patch is a
	    //        GROUND OVERLAY and renders into no clickmap, so the pick pass Click starts below has nothing
	    //        of it to resolve; the test is its own ring projected, run here, so it answers inside this
	    //        event. Consumed when it hits -- no wdgmsg, no walk -- and a press on no patch falls through
	    //        to Click completely untouched. Last in the chain on purpose: the plob, the map grab and the
	    //        RTS layer are the client's own gestures and come first.
	} else {
	    new Click(ev.c, ev.b).run();
	}
	return(true);
    }
    
    public void mousemove(MouseMoveEvent ev) {
	// addon: 044.4 — hover and drag over a standing panel, on the same terms as the press above. A camera
	//        drag or a map grab already owns the pointer, so neither is interrupted.
	if((camdrag == null) && (grab == null)
	   && io.brodgar.addon.AddonManager.onSurfaceMouseMove(this, ev))
	    return;
	if(grab != null)
	    grab.mmousemove(ev.c);
	Loader.Future<Plob> placing_l = this.placing;
	if(camdrag != null) {
	    camera.drag(ev.c);
	} else if((placing_l != null) && placing_l.done()) {
	    Plob placing = placing_l.get();
	    if((placing.lastmc == null) || !placing.lastmc.equals(ev.c)) {
		placing.new Adjust(ev.c, ui.modflags()).run();
	    }
	}
    }
    
    /* addon: THE POINTER'S PICK PASS (hafen.ui():mouse():pick(), m:on("PickChanged", fn)). The hover is
     * dispatched EVERY FRAME and carries whether this view is the thing under the pointer, which is exactly
     * the question the pick answers for -- and it is the right seam rather than mousemove because the world
     * moves under a pointer that is standing still. Nothing is picked unless an addon holds a live
     * subscription; the pacing and the readback are io.brodgar.addon.PointerPick's.
     *   A camera drag is not aiming at anything and a placement ghost is already paying for a readback of
     * its own on this very frame, so both read as "the pointer is on nothing" rather than as a second pick. */
    public boolean mousehover(MouseHoverEvent ev, boolean hovering) {
	io.brodgar.addon.AddonManager.onPointerHover(this, ev.c,
						     hovering && (camdrag == null) && (this.placing == null));
	return(super.mousehover(ev, hovering));
    }

    public boolean mouseup(MouseUpEvent ev) {
	// addon: 044.4 — the release of the gesture the press above started, delivered to the panel that took it
	//        even if the pointer has since left it.
	if((camdrag == null) && (grab == null)
	   && io.brodgar.addon.AddonManager.onSurfaceMouseUp(this, ev))
	    return(true);
	if(ev.b == 2) {
	    endcamdrag();
	} else if(grab != null) {
	    grab.mmouseup(ev.c, ev.b);
	}
	return(true);
    }

    public boolean mousewheel(MouseWheelEvent ev) {
	Loader.Future<Plob> placing_l = this.placing;
	if((grab != null) && grab.mmousewheel(ev.c, ev.a))
	    return(true);
	// addon: 044.4 — the wheel over a standing panel is the panel's, and it stays the panel's even when
	//        nothing inside it uses the wheel: a window on the flat UI blocks the camera zoom under it the
	//        same way, and this feature's rule is that the world one behaves identically.
	if(io.brodgar.addon.AddonManager.onSurfaceMouseWheel(this, ev))
	    return(true);
	if((placing_l != null) && placing_l.done()) {
	    Plob placing = placing_l.get();
	    if(placing.adjust.rotate(placing, ev, ui.modflags()))
		return(true);
	}
	return(camera.wheel(ev));
    }
    
    public boolean drop(final Coord cc, Coord ul) {
	new Hittest(cc) {
	    public void hit(Coord pc, Coord2d mc, ClickData inf) {
		wdgmsg("drop", pc, mc.floor(posres), ui.modflags());
	    }
	}.run();
	return(true);
    }
    
    public boolean iteminteract(Coord cc, Coord ul) {
	new Hittest(cc) {
	    public void hit(Coord pc, Coord2d mc, ClickData inf) {
		Object[] args = {pc, mc.floor(posres), ui.modflags()};
		if(inf != null)
		    args = Utils.extend(args, inf.clickargs());
		wdgmsg("itemact", args);
	    }
	}.run();
	return(true);
    }

    /* addon: resolve the Gob a click landed on, unwrapping the composite clickable that player/animal
     * gobs use. Returns null for the ground or non-gobs.
     * PUBLIC so the pointer's pick pass reaches the same answer a click does
     * (io.brodgar.addon.PointerPick -> hafen.ui():mouse():pick()). One unwrapping, not two:
     * a second copy in the bridge would be the one that forgets CompositeClick. */
    public static Gob clickedgob(ClickData inf) {
	if(inf == null)
	    return(null);
	if(inf.ci instanceof Gob.GobClick)
	    return(((Gob.GobClick)inf.ci).gob);
	if(inf.ci instanceof Composited.CompositeClick)
	    return(((Composited.CompositeClick)inf.ci).gi.gob);
	return(null);
    }

    public boolean keydown(KeyDownEvent ev) {
	Loader.Future<Plob> placing_l = this.placing;
	if((placing_l != null) && placing_l.done()) {
	    Plob placing = placing_l.get();
	    if((ev.code == KeyEvent.VK_LEFT) && placing.adjust.rotate(placing, new MouseWheelEvent(Coord.z, -1, -1), ui.modflags()))
		return(true);
	    if((ev.code == KeyEvent.VK_RIGHT) && placing.adjust.rotate(placing, new MouseWheelEvent(Coord.z, 1, 1), ui.modflags()))
		return(true);
	}
	if(camera.keydown(ev))
	    return(true);
	return(super.keydown(ev));
    }

    public static final KeyBinding kb_grid = KeyBinding.get("grid", KeyMatch.forchar('G', KeyMatch.C));
    public boolean globtype(GlobKeyEvent ev) {
	if(kb_grid.key().match(ev)) {
	    showgrid(gridlines == null);
	    return(true);
	}
	return(super.globtype(ev));
    }

    public Object tooltip(Coord c, Widget prev) {
	if(selection != null) {
	    if(selection.tt != null)
		return(selection.tt);
	}
	return(super.tooltip(c, prev));
    }

    public class GrabXL implements Grabber {
	private final Grabber bk;
	public boolean mv = false;

	public GrabXL(Grabber bk) {
	    this.bk = bk;
	}

	public boolean mmousedown(Coord cc, final int button) {
	    new Maptest(cc) {
		public void hit(Coord pc, Coord2d mc) {
		    bk.mmousedown(mc.round(), button);
		}
	    }.run();
	    return(true);
	}

	public boolean mmouseup(Coord cc, final int button) {
	    new Maptest(cc) {
		public void hit(Coord pc, Coord2d mc) {
		    bk.mmouseup(mc.round(), button);
		}
	    }.run();
	    return(true);
	}

	public boolean mmousewheel(Coord cc, final int amount) {
	    new Maptest(cc) {
		public void hit(Coord pc, Coord2d mc) {
		    bk.mmousewheel(mc.round(), amount);
		}
	    }.run();
	    return(true);
	}

	public void mmousemove(Coord cc) {
	    if(mv) {
		new Maptest(cc) {
		    public void hit(Coord pc, Coord2d mc) {
			bk.mmousemove(mc.round());
		    }
		}.run();
	    }
	}
    }

    public static final OverlayInfo selol = new OverlayInfo() {
	    final Material mat = new Material(new BaseColor(255, 255, 0, 32), States.maskdepth);

	    public Collection<String> tags() {
		return(Arrays.asList("show"));
	    }

	    public Material mat() {return(mat);}
	};
    public class Selector implements Grabber {
	public final Coord max;
	public Coord sc;
	public int modflags;
	private MCache.RectOverlay ol;
	private UI.Grab mgrab;
	private Text tt;
	final GrabXL xl = new GrabXL(this) {
		public boolean mmousedown(Coord cc, int button) {
		    if(button != 1)
			return(false);
		    return(super.mmousedown(cc, button));
		}
		public boolean mmousewheel(Coord cc, int amount) {
		    return(false);
		}
	    };

	{
	    grab(xl);
	}

	public Selector(Coord max) {
	    this.max = max;
	}

	public boolean mmousedown(Coord mc, int button) {
	    synchronized(MapView.this) {
		if(selection != this)
		    return(false);
		if(sc != null) {
		    glob.map.remove(ol);
		    mgrab.remove();
		}
		sc = mc.div(MCache.tilesz2);
		modflags = ui.modflags();
		xl.mv = true;
		mgrab = ui.grabmouse(MapView.this);
		ol = glob.map.new RectOverlay(selol, Area.sized(sc, new Coord(1, 1)));
		glob.map.add(ol);
		return(true);
	    }
	}

	public Coord getec(Coord mc) {
	    Coord tc = mc.div(MCache.tilesz2);
	    if(max != null) {
		Coord dc = tc.sub(sc);
		tc = sc.add(Utils.clip(dc.x, -(max.x - 1), (max.x - 1)),
			    Utils.clip(dc.y, -(max.y - 1), (max.y - 1)));
	    }
	    return(tc);
	}

	public boolean mmouseup(Coord mc, int button) {
	    synchronized(MapView.this) {
		if(sc != null) {
		    Coord ec = getec(mc);
		    xl.mv = false;
		    tt = null;
		    glob.map.remove(ol);
		    mgrab.remove();
		    wdgmsg("sel", sc, ec, modflags);
		    sc = null;
		}
		return(true);
	    }
	}

	public boolean mmousewheel(Coord mc, int amount) {
	    return(false);
	}

	public void mmousemove(Coord mc) {
	    synchronized(MapView.this) {
		if(sc != null) {
		    Coord tc = getec(mc);
		    Coord c1 = new Coord(Math.min(tc.x, sc.x), Math.min(tc.y, sc.y));
		    Coord c2 = new Coord(Math.max(tc.x, sc.x), Math.max(tc.y, sc.y));
		    ol.update(new Area(c1, c2.add(1, 1)));
		    tt = Text.render(String.format("%d\u00d7%d", c2.x - c1.x + 1, c2.y - c1.y + 1));
		}
	    }
	}

	public void destroy() {
	    synchronized(MapView.this) {
		if(sc != null) {
		    glob.map.remove(ol);
		    mgrab.remove();
		}
		release(xl);
	    }
	}
    }

    private Camera makecam(Class<? extends Camera> ct, String... args) {
	try {
	    try {
		Constructor<? extends Camera> cons = ct.getConstructor(MapView.class, String[].class);
		return(cons.newInstance(new Object[] {this, args}));
	    } catch(IllegalAccessException e) {
	    } catch(NoSuchMethodException e) {
	    }
	    try {
		Constructor<? extends Camera> cons = ct.getConstructor(MapView.class);
		return(cons.newInstance(new Object[] {this}));
	    } catch(IllegalAccessException e) {
	    } catch(NoSuchMethodException e) {
	    }
	} catch(InstantiationException e) {
	    throw(new Error(e));
	} catch(InvocationTargetException e) {
	    if(e.getCause() instanceof RuntimeException)
		throw((RuntimeException)e.getCause());
	    throw(new RuntimeException(e));
	}
	throw(new RuntimeException("No valid constructor found for camera " + ct.getName()));
    }

    /* rts: one camera across the characters, not one per character. Called on every switch of screen
     * with the camera the session losing it was being played with: the type is adopted first -- `:cam`
     * installs a camera on the view that is drawn, so the others are still on whatever they were built
     * with -- and then its state is copied over by Camera.restate.
     *
     * Rebuilt bare, with none of the arguments `:cam` was given, because restate copies every field a
     * camera parsed those arguments into anyway. A type that cannot be built here is left alone rather
     * than reported: the view is a frame from being drawn, and its own camera is a working camera. */
    public void adoptcam(Camera from, Coord2d off) {
	if((from == null) || (from == camera))
	    return;
	if(from.getClass() != camera.getClass()) {
	    try {
		camera = makecam(from.getClass());
	    } catch(RuntimeException e) {
		return;
	    }
	}
	camera.restate(from, off);
    }

    /* cam: a player who has never picked a camera -- or whose pick names none the client has -- comes up
     * on the default camera, where upstream came up on ortho. */
    private Camera restorecam() {
	Class<? extends Camera> ct = camtypes.get(Utils.getpref("defcam", null));
	if(ct == null)
	    return(new DefaultCam());
	String[] args = (String [])Utils.deserialize(Utils.getprefb("camargs", null));
	if(args == null) args = new String[0];
	try {
	    return(makecam(ct, args));
	} catch(Exception e) {
	    return(new DefaultCam());
	}
    }

    /* addon: (066.2) every name :cam takes, in declaration order. The registry is private and each
     * camera registers itself from its own static block, so this is the only way anything outside
     * MapView can learn which names exist -- and it is what both the dropdown and setcam's own
     * refusal read, so no second list of camera names is kept anywhere. */
    public static List<String> camnames() {
	return(new ArrayList<String>(camtypes.keySet()));
    }

    /* addon: (066.2) the name of the camera actually INSTALLED, which is not what the defcam pref
     * says while the RTS mode has swapped one in without writing it. null for a camera no static
     * block registered -- OrthoCam is real and has no name. */
    public String camname() {
	Class<? extends Camera> ct = camera.getClass();
	for(Map.Entry<String, Class<? extends Camera>> e : camtypes.entrySet()) {
	    if(e.getValue() == ct)
		return(e.getKey());
	}
	return(null);
    }

    /* addon: (066.2) the one writer of the camera and its two preferences. The :cam command, the
     * Options ▸ Camera dropdown and Lua all end here, so a camera chosen one way reads back the same
     * through the other two. Unchecked, because the console catches it and the dropdown offers no
     * name that is not in the registry. */
    public void setcam(String name, String... args) {
	Class<? extends Camera> ct = camtypes.get(name);
	if(ct == null)
	    throw(new IllegalArgumentException("no such camera: " + name + " -- the client has " + String.join(", ", camnames())));
	endcamdrag();   // the camera being dragged is about to stop existing -- see endcamdrag
	camera = makecam(ct, args);
	Utils.setpref("defcam", name);
	Utils.setprefb("camargs", Utils.serialize(args));
    }

    private Map<String, Console.Command> cmdmap = new TreeMap<String, Console.Command>();
    {
	cmdmap.put("cam", new Console.Command() {
		public void run(Console cons, String[] args) throws Exception {
		    if(args.length >= 2)
			setcam(args[1], Utils.splice(args, 2));
		}
	    });
	/* 068: what the remembered ground's source is based on, what it has read back and what it
	 * costs. The request counts are the ones that matter: a source filled from the map database
	 * that puts anything on the wire is asking the server about ground the character is nowhere
	 * near, which is the one thing this must not do.
	 *
	 * 120.1: it takes no argument, because the three settings are Options ▸ Game ▸ Client's and a
	 * console argument beside a checkbox is a second spelling of one setting. What it reports is the
	 * same four numbers an addon reads back through hafen.client():profiling():render(). */
	cmdmap.put("recall", new Console.Command() {
		public void run(Console cons, String[] args) throws Exception {
		    if(args.length >= 2)
			throw(new Exception("recall: takes no argument -- the settings are Options \u25b8 Game \u25b8 Performance,"
					    + " under View distance"));
		    io.brodgar.session.Recall r = recall;
		    if(r == null)
			throw(new Exception("recall: no source yet -- no minimap to take a session location from"));
		    for(String ln : r.report())
			cons.out.println(ln);
		    cons.out.println(String.format("recall: drawing %s, range %d grids, raster %s",
						   recallon ? "on" : "off",
						   recallrange,
						   (s_recall == null) ? "out of the scene" : "in the scene"));
		    /* The other two of the four are the source's own, on the line report() prints above:
		     * each number is stated once, in the one place that owns it. */
		    cons.out.println(String.format("recall: cuts drawn %d of %d, cuts wanted %d",
						   recallcutsdrawn(), recallcutcap((recallterrain == null) ? 0 : recallterrain.grids.size()),
						   recallcutswanted()));
		    io.brodgar.session.RecallLod lod = recalllod;
		    if(lod != null)
			cons.out.println(String.format("recall: far cells drawn %d, wanted %d, in flight %d; grids drawn whole %d, wanted whole %d",
						       lod.ndrawn, lod.nwanted(), lod.nbusy, lod.nwhole, lod.nwholewanted));
		}
	    });
	/* addon: why the scene's slots are drawn one draw call each (InstanceList.census): the summary on the
	 * console, the whole report in instcensus.txt beside the client. */
	cmdmap.put("instcensus", (cons, args) -> {
	    if(instancer == null)
		throw(new Exception("instcensus: no scene drawn yet"));
	    java.util.List<String> lines;
	    try(Locked lk = tree.lock()) {
		lines = new ArrayList<>();
		RecallTerrain rt = recallterrain;
		io.brodgar.perf.FrustumList fl = frustum;
		lines.add(String.format("activity at %.1f s: remembered-ground grids made %d (drawn now %d, from %d cut meshes); frustum boxes taken %d new, %d moved",
					Utils.rtime(), (rt == null) ? 0 : rt.nmerges, (rt == null) ? 0 : rt.merged.size(), (rt == null) ? 0 : rt.mergedsource(),
					(fl == null) ? 0 : fl.nnewbox, (fl == null) ? 0 : fl.nmovedbox));
		lines.add(String.format("activity: shadow maps drawn %d, from a moved light camera %d; suns put in the scene %d",
					nsmapdraws, nsmapmoves, nsuns));
		lines.addAll(instancer.census());
		if(slist != null)
		    lines.addAll(slist.census());
		else
		    lines.add("shadows: off");
	    }
	    java.nio.file.Path f = java.nio.file.Paths.get("instcensus.txt").toAbsolutePath();
	    java.nio.file.Files.write(f, lines, java.nio.charset.StandardCharsets.UTF_8);
	    for(int i = 0; i < Math.min(lines.size(), 12); i++)
		cons.out.println(lines.get(i));
	    cons.out.println("instcensus: the whole report is in " + f);
	});
	cmdmap.put("whyload", (cons, args) -> {
	    Loading l = lastload;
	    if(l == null)
		throw(new Exception("Not loading"));
	    l.printStackTrace(cons.out);
	});
    }
    public Map<String, Console.Command> findcmds() {
	return(cmdmap);
    }

    static {
	Console.setscmd("placegrid", (cons, args) -> {
	    if((plobpgran = Double.parseDouble(args[1])) < 0)
		plobpgran = 0;
	    Utils.setprefd("plobpgran", plobpgran);
	});
	Console.setscmd("placeangle", (cons, args) -> {
	    if((plobagran = Double.parseDouble(args[1])) < 2)
		plobagran = 2;
	    Utils.setprefd("plobagran", plobagran);
	});
	Console.setscmd("clickfuzz", (cons, args) -> {
	    if((gobclfuzz = Integer.parseInt(args[1])) < 0)
		gobclfuzz = 0;
	});
	Console.setscmd("clickdb", (cons, args) -> {
	    clickdb = Utils.parsebool(args[1], false);
	});
    }
}
