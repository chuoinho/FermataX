package me.aap.fermata.xf;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import java.lang.reflect.Method;

import me.aap.utils.log.Log;

/**
 * Keeps the car picture moving while the app is in the background or the phone is locked.
 * <p>
 * Newer Android Auto hosts render the car screen in a virtual display window that OEM power/frame
 * managers (notably Samsung OneUI's "stop animation in background states") do not count as visible
 * on the phone. Posting an empty {@code CALLBACK_INPUT} to {@link Choreographer} 4 times per second
 * while {@code MainCarActivity} is active keeps frame scheduling alive with zero special permissions,
 * even while the phone screen is locked.
 */
public final class XfKeepDrawing {
	private static final int TICK_MS = 250;
	private static final int CALLBACK_INPUT = 0; // Choreographer.CALLBACK_INPUT
	private static final Handler main = new Handler(Looper.getMainLooper());
	private static final Runnable noop = () -> {
	};
	@Nullable
	private static View view;
	@Nullable
	private static Method postCallback;
	private static boolean ticking;
	private static boolean postFailed;
	private static final Runnable tick = new Runnable() {
		@Override
		public void run() {
			if (!ticking) return;
			if (!postInputCallback()) {
				ticking = false;
				return;
			}
			main.postDelayed(this, TICK_MS);
		}
	};

	private XfKeepDrawing() {
	}

	/** Samsung OneUI explicitly halts background window animations without an input pulse or overlay. */
	public static boolean isSamsung() {
		return "samsung".equalsIgnoreCase(Build.MANUFACTURER);
	}

	public static boolean allowed(Context ctx) {
		try {
			return Settings.canDrawOverlays(ctx);
		} catch (RuntimeException ex) {
			return false;
		}
	}

	/** Opens the "Display over other apps" setting for this app. */
	public static void open(Context ctx) {
		Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
				Uri.parse("package:" + ctx.getPackageName()));
		i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
		try {
			ctx.startActivity(i);
		} catch (RuntimeException ex) {
			try {
				ctx.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
						.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
			} catch (RuntimeException ex2) {
				Log.e(ex2, "Failed to open the overlay setting");
			}
		}
	}

	/** Main thread only: Choreographer is thread-local. */
	private static boolean postInputCallback() {
		if (postFailed) return false;
		try {
			Method m = postCallback;
			if (m == null) {
				m = Choreographer.class.getDeclaredMethod("postCallback", int.class, Runnable.class,
						Object.class);
				m.setAccessible(true);
				postCallback = m;
			}
			m.invoke(Choreographer.getInstance(), CALLBACK_INPUT, noop, null);
			return true;
		} catch (Throwable ex) {
			postFailed = true;
			Log.w("Car keep-drawing input callback unavailable: ", ex);
			return false;
		}
	}

	/** Called on the main thread when the car screen starts. */
	public static void start(Context ctx) {
		if (!ticking && !postFailed) {
			ticking = true;
			main.removeCallbacks(tick);
			main.post(tick);
			Log.i("Car keep-drawing frame keeper started");
		}
		if (view != null) return;
		Context app = ctx.getApplicationContext();
		if (!isSamsung() || !allowed(app)) return;
		try {
			WindowManager wm = app.getSystemService(WindowManager.class);
			if (wm == null) return;
			WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
					WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
					WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
							WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE |
							WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
					PixelFormat.TRANSLUCENT);
			lp.gravity = Gravity.TOP | Gravity.START;
			lp.setTitle("FermataX Car KeepDrawing");
			View v = new View(app);
			// One alpha step above 0 so window managers do not cull a completely transparent surface
			v.setBackgroundColor(0x01000000);
			wm.addView(v, lp);
			view = v;
		} catch (RuntimeException ex) {
			Log.w("Car keep-drawing overlay skipped: ", ex);
		}
	}

	/** Called when the car screen is destroyed. */
	public static void stop(Context ctx) {
		ticking = false;
		main.removeCallbacks(tick);
		View v = view;
		if (v == null) return;
		view = null;
		try {
			WindowManager wm = ctx.getApplicationContext().getSystemService(WindowManager.class);
			if (wm != null) wm.removeViewImmediate(v);
		} catch (RuntimeException ex) {
			Log.w("Car keep-drawing overlay remove failed: ", ex);
		}
	}
}
