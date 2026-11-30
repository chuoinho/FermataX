package me.aap.fermata.xf;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import me.aap.fermata.BuildConfig;
import me.aap.fermata.R;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.utils.log.Log;

/**
 * Checks whether the installed APK carries the Google Play Store install source record required by
 * Android Auto to display sideloaded video/projection apps, and coordinates self-reinstallation via
 * {@code XfInstallFixActivity} (Simple system installer intent, or Wireless Debugging unified with
 * PhoneApps {@code LocalAdb}).
 * <p>
 * Note: Unlike xFermaTube, FermataX deliberately preserves {@code files/adb/identity} after the fix
 * completes so that PhoneApps wireless ADB pairing remains intact without re-pairing.
 */
public final class XfInstallFix {
	public static final String PLAY_STORE = "com.android.vending";
	public static final String SHELL = "com.android.shell";
	public static final int WAY_SIMPLE = 1;
	public static final int WAY_SHELL = 2;

	public enum Verdict {
		GOOD,
		BAD,
		UNKNOWN
	}

	private static final String ACTIVITY = "me.app.fermatax.auto.xf.XfInstallFixActivity";
	private static final String PREFS = "xf_install_fix";
	private static final String STARTED = "started";
	private static final String STARTED_UPDATED = "startedUpdated";
	private static final String STARTED_WAY = "startedWay";
	private static final String SIMPLE_FAILED = "simpleFailed";
	private static final String SHELL_FAILED = "shellFailed";
	private static final String SKIPPED = "skipped";
	private static final long RESULT_WINDOW_MS = 15 * 60 * 1000L;
	private static volatile boolean running;

	private XfInstallFix() {
	}

	public static String installer(Context ctx) {
		try {
			PackageManager pm = ctx.getPackageManager();
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
				return pm.getInstallSourceInfo(ctx.getPackageName()).getInstallingPackageName();
			}
			return pm.getInstallerPackageName(ctx.getPackageName());
		} catch (Exception ex) {
			return "?";
		}
	}

	public static String initiator(Context ctx) {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
		try {
			return ctx.getPackageManager().getInstallSourceInfo(ctx.getPackageName()).getInitiatingPackageName();
		} catch (Exception ex) {
			return "?";
		}
	}

	public static Verdict verdict(Context ctx) {
		return verdict(installer(ctx), initiator(ctx), Build.VERSION.SDK_INT);
	}

	public static Verdict verdict(String installer, String initiator, int sdk) {
		if ("?".equals(installer)) return Verdict.UNKNOWN;
		if (!PLAY_STORE.equals(installer)) return Verdict.BAD;
		if (sdk < Build.VERSION_CODES.R) return Verdict.GOOD;
		if (SHELL.equals(initiator)) return Verdict.BAD;
		if (PLAY_STORE.equals(initiator) || ((initiator != null) && initiator.contains("packageinstaller"))) {
			return Verdict.GOOD;
		}
		return Verdict.UNKNOWN;
	}

	public static boolean needed(Context ctx) {
		return verdict(ctx) == Verdict.BAD;
	}

	public static boolean offered(Context ctx) {
		return verdict(ctx) != Verdict.GOOD;
	}

	public static boolean available(Context ctx) {
		if (!BuildConfig.AUTO) return false;
		try {
			return ctx.getPackageManager().resolveActivity(intent(ctx), 0) != null;
		} catch (Exception ex) {
			return false;
		}
	}

	public static void open(Context ctx) {
		try {
			ctx.startActivity(intent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
		} catch (RuntimeException ex) {
			Log.e(ex, "Failed to open the install fix");
		}
	}

	private static Intent intent(Context ctx) {
		return new Intent().setClassName(ctx.getPackageName(), ACTIVITY);
	}

	private static SharedPreferences prefs(Context ctx) {
		return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
	}

	private static long updated(Context ctx) {
		try {
			return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
		} catch (Exception ex) {
			return 0;
		}
	}

	/** Written synchronously because replacing the APK terminates this process. */
	public static void markStarted(Context ctx, int way) {
		running = true;
		prefs(ctx).edit().putLong(STARTED, System.currentTimeMillis()).putLong(STARTED_UPDATED, updated(ctx))
				.putInt(STARTED_WAY, way).commit();
	}

	public static void handedOver() {
		running = false;
	}

	public static void clearStarted(Context ctx) {
		running = false;
		prefs(ctx).edit().remove(STARTED).remove(STARTED_UPDATED).remove(STARTED_WAY).apply();
	}

	public static boolean simpleFailed(Context ctx) {
		return prefs(ctx).getBoolean(SIMPLE_FAILED, false);
	}

	public static void skipSimple(Context ctx) {
		prefs(ctx).edit().putBoolean(SIMPLE_FAILED, true).apply();
	}

	public static boolean shellFailed(Context ctx) {
		return prefs(ctx).getBoolean(SHELL_FAILED, false);
	}

	public static void resetFailed(Context ctx) {
		prefs(ctx).edit().remove(SIMPLE_FAILED).remove(SHELL_FAILED).apply();
	}

	/**
	 * Runs on phone startup (never on the car screen). Reports the outcome of a just-completed
	 * reinstall, or offers the 1-tap fix when the install source would cause Android Auto to hide
	 * the projection app.
	 */
	public static boolean checkAtStartup(MainActivityDelegate a) {
		if (!BuildConfig.AUTO || a.isCarActivityNotMirror() || running) return false;
		try {
			Context ctx = a.getContext();
			SharedPreferences sp = prefs(ctx);
			Verdict verdict = verdict(ctx);
			boolean fixed = verdict == Verdict.GOOD;
			long updated = updated(ctx);
			long started = sp.getLong(STARTED, 0);
			if (fixed && (simpleFailed(ctx) || shellFailed(ctx))) {
				resetFailed(ctx);
			}

			if (started != 0) {
				long startedUpdated = sp.getLong(STARTED_UPDATED, updated);
				int way = sp.getInt(STARTED_WAY, 0);
				sp.edit().remove(STARTED).remove(STARTED_UPDATED).remove(STARTED_WAY).apply();
				boolean reinstalled = (updated != 0) && (updated != startedUpdated);
				boolean ignored = reinstalled && (verdict == Verdict.BAD) && (way != 0);
				if (ignored) sp.edit().putBoolean((way == WAY_SHELL) ? SHELL_FAILED : SIMPLE_FAILED, true).apply();
				long age = System.currentTimeMillis() - started;
				if ((age >= 0) && (age < RESULT_WINDOW_MS)) {
					if (fixed) {
						String msg = ctx.getString(R.string.xf_fix_done) +
								((way == WAY_SHELL) ? "\n\n" + ctx.getString(R.string.xf_fix_done_wireless) : "");
						a.getHandler().post(() -> show(a, R.string.xf_fix_done_title, msg, 0, null, R.string.xf_close, null));
						return true;
					}
					if ((verdict == Verdict.BAD) && available(ctx)) {
						int msg = ignored ? R.string.xf_fix_ignored : R.string.xf_fix_unfinished;
						a.getHandler().post(() -> show(a, R.string.xf_fix_title, ctx.getString(msg),
								R.string.xf_fix_open, () -> open(ctx), R.string.xf_close, null));
						return true;
					}
				}
			}

			if ((verdict != Verdict.BAD) || !available(ctx)) return false;
			if (sp.getLong(SKIPPED, 0) == updated) return false;
			String from = installer(ctx);
			String by = initiator(ctx);
			a.getHandler().post(() -> show(a, R.string.xf_fix_ask_title,
					ctx.getString(R.string.xf_fix_ask, (from == null) ? "none" : from, (by == null) ? "none" : by),
					R.string.xf_fix_now, () -> open(ctx),
					R.string.xf_mic_later, () -> sp.edit().putLong(SKIPPED, updated).apply()));
			return true;
		} catch (Exception ex) {
			Log.e(ex, "Install source check failed");
			return false;
		}
	}

	private static void show(MainActivityDelegate a, int title, String message, int positive,
			Runnable onPositive, int negative, Runnable onNegative) {
		try {
			var b = a.createDialogBuilder().setTitle(title).setMessage(message)
					.setNegativeButton(negative, (d, w) -> {
						if (onNegative != null) onNegative.run();
					});
			if (positive != 0) b.setPositiveButton(positive, (d, w) -> {
				if (onPositive != null) onPositive.run();
			});
			b.show();
		} catch (RuntimeException ex) {
			Log.e(ex, "Failed to show the install fix dialog");
		}
	}
}
