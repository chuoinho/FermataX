package me.app.fermatax.auto.xf;

import static me.aap.utils.async.Completed.completedVoid;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.RemoteInput;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.android.AdbMdns;
import me.aap.fermata.R;
import me.aap.fermata.xf.XfInstallFix;
import me.aap.utils.app.App;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.async.Promise;
import me.aap.utils.log.Log;
import me.app.fermatax.auto.carapps.adb.AdbConnectPort;
import me.app.fermatax.auto.carapps.adb.AdbPairing;
import me.app.fermatax.auto.carapps.adb.LocalAdb;

/**
 * Reinstalls the app with Google Play Store recorded as the installer via the phone's own Wireless
 * Debugging, unified with PhoneApps {@link LocalAdb} (sharing {@code files/adb/identity} and
 * {@code WRITE_SECURE_SETTINGS}).
 * <p>
 * If PhoneApps was already paired earlier, no pairing code is requested — and if
 * {@code WRITE_SECURE_SETTINGS} is already held, Wireless Debugging is turned on automatically if
 * currently toggled off. Conversely, pairing here also grants {@code WRITE_SECURE_SETTINGS} so
 * PhoneApps is ready without pairing a second time.
 */
public final class XfInstallFixer {
	public enum State {
		IDLE, CHECKING, NO_WIRELESS, NOTIFICATIONS_OFF, WAITING_CODE, PAIRING, WRONG_CODE, PAIR_FAILED,
		INSTALLING, FAILED
	}

	private static final String GOOGLE_INSTALLER = "com.google.android.packageinstaller";
	private static final String AOSP_INSTALLER = "com.android.packageinstaller";
	private static final String ADB_WIFI = "adb_wifi_enabled";
	private static final String CHANNEL = "xf_install_fix";
	private static final int NOTIFICATION_ID = 0x5f1c;
	private static final String KEY_CODE = "code";
	private static final long PAIRING_PORT_TIMEOUT_MS = 8000;
	private static final long CONNECT_PORT_TIMEOUT_MS = 5000;
	private static final long RECEIVER_HOLD_MS = 9000;
	private static final long REPLY_TIMEOUT_MS = 10 * 60 * 1000L;

	private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();
	private static volatile State state = State.IDLE;
	private static volatile String detail = "";
	private static boolean pairingWatch;

	private XfInstallFixer() {
	}

	public static State state() {
		return state;
	}

	public static String detail() {
		return detail;
	}

	/** Android 14+ when Tier 1 installer strips extras, excluding Samsung (which strips shell extras too). */
	public static boolean supported() {
		return (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) &&
				!"samsung".equalsIgnoreCase(Build.MANUFACTURER);
	}

	@Nullable
	static ComponentName systemInstaller(Context ctx) {
		ComponentName best = null;
		int bestRank = Integer.MAX_VALUE;
		for (ResolveInfo ri : installers(ctx)) {
			if (!isSystem(ri)) continue;
			String p = ri.activityInfo.packageName;
			int rank = GOOGLE_INSTALLER.equals(p) ? 0 : AOSP_INSTALLER.equals(p) ? 1 : 2;
			if (rank < bestRank) {
				best = new ComponentName(p, ri.activityInfo.name);
				bestRank = rank;
			}
		}
		return best;
	}

	static boolean hasOtherInstaller(Context ctx) {
		for (ResolveInfo ri : installers(ctx)) {
			if (!isSystem(ri)) return true;
		}
		return false;
	}

	static Intent installIntent(Context ctx) {
		return new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(XfApkProvider.uri(ctx), XfApkProvider.MIME);
	}

	private static List<ResolveInfo> installers(Context ctx) {
		try {
			return ctx.getPackageManager().queryIntentActivities(installIntent(ctx), PackageManager.MATCH_DEFAULT_ONLY);
		} catch (RuntimeException ex) {
			Log.e(ex, "Failed to look for package installers");
			return List.of();
		}
	}

	private static boolean isSystem(ResolveInfo ri) {
		return (ri.activityInfo != null) && (ri.activityInfo.applicationInfo != null) &&
				((ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0);
	}

	public static void addListener(Runnable listener) {
		listeners.add(listener);
	}

	public static void removeListener(Runnable listener) {
		listeners.remove(listener);
	}

	public static void reset(Context c) {
		Context ctx = c.getApplicationContext();
		boolean opened;
		synchronized (XfInstallFixer.class) {
			if (busy()) return;
			opened = state == State.INSTALLING;
			state = State.IDLE;
		}
		if (opened) XfInstallFix.clearStarted(ctx);
		try {
			NotificationManagerCompat.from(ctx).cancel(NOTIFICATION_ID);
		} catch (RuntimeException ex) {
			Log.e(ex, "Failed to cancel the install fix notification");
		}
		notifyListeners();
	}

	static boolean busy() {
		State s = state;
		return (s == State.CHECKING) || (s == State.PAIRING);
	}

	/** If PhoneApps already granted WRITE_SECURE_SETTINGS, enable Wireless Debugging automatically. */
	private static void ensureWirelessIfPermitted(Context ctx) {
		try {
			if (ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
					PackageManager.PERMISSION_GRANTED) {
				if (Settings.Global.getInt(ctx.getContentResolver(), ADB_WIFI, 0) == 0) {
					Settings.Global.putInt(ctx.getContentResolver(), ADB_WIFI, 1);
				}
			}
		} catch (Throwable ignored) {
		}
	}

	public static void start(Context c) {
		Context ctx = c.getApplicationContext();
		synchronized (XfInstallFixer.class) {
			if (busy()) return;
			state = State.CHECKING;
		}
		notifyListeners();
		LocalAdb adb;
		try {
			adb = new LocalAdb(ctx);
		} catch (Throwable t) {
			Log.e(t, "Cannot prepare ADB");
			fail(ctx, "ADB: " + t.getClass().getSimpleName());
			return;
		}
		if (adb.hasKey()) ensureWirelessIfPermitted(ctx);
		port(ctx, null, CONNECT_PORT_TIMEOUT_MS).onCompletion((port, err) -> {
			if ((err != null) || (port == null)) {
				adb.close();
				setState(State.NO_WIRELESS);
			} else if (!adb.hasKey()) {
				adb.close();
				askCode(ctx, State.WAITING_CODE);
			} else {
				launch(ctx, adb, port, true);
			}
		});
	}

	public static void askAgain(Context c) {
		State s = state;
		if ((s == State.NOTIFICATIONS_OFF) || (s == State.WAITING_CODE)) askCode(c, State.WAITING_CODE);
		else if ((s == State.WRONG_CODE) || (s == State.PAIR_FAILED)) askCode(c, s);
	}

	private static void askCode(Context c, State s) {
		Context ctx = c.getApplicationContext();
		if (!notificationsOn(ctx)) {
			setState(State.NOTIFICATIONS_OFF);
			return;
		}
		setState(s);
		post(ctx, codeText(s, false), true, false);
		watchPairingWindow(ctx);
	}

	private static int codeText(State s, boolean windowFound) {
		return (s == State.WRONG_CODE) ? R.string.xf_fix_wrong_code :
				(s == State.PAIR_FAILED) ? R.string.xf_fix_pair_failed :
						windowFound ? R.string.xf_fix_notif_found : R.string.xf_fix_notif_prompt;
	}

	private static void watchPairingWindow(Context ctx) {
		synchronized (XfInstallFixer.class) {
			if (pairingWatch) return;
			pairingWatch = true;
		}
		port(ctx, AdbMdns.SERVICE_TYPE_TLS_PAIRING, REPLY_TIMEOUT_MS).onCompletion((port, err) -> {
			synchronized (XfInstallFixer.class) {
				pairingWatch = false;
			}
			if ((err != null) || (port == null)) return;
			State s = state;
			if ((s == State.WAITING_CODE) || (s == State.WRONG_CODE) || (s == State.PAIR_FAILED)) {
				post(ctx, codeText(s, true), true, true);
			}
		});
	}

	static FutureSupplier<Void> submit(Context c, @Nullable String input) {
		Context ctx = c.getApplicationContext();
		boolean valid = (input != null) && input.matches("[0-9]{6}");
		synchronized (XfInstallFixer.class) {
			if (busy() || (state == State.INSTALLING)) return completedVoid();
			if (valid) state = State.PAIRING;
		}
		if (!valid) {
			askCode(ctx, State.WRONG_CODE);
			return completedVoid();
		}
		notifyListeners();
		post(ctx, R.string.xf_fix_working, false, false);
		LocalAdb adb;
		try {
			adb = new LocalAdb(ctx);
		} catch (Throwable t) {
			Log.e(t, "Cannot prepare the ADB pairing");
			askCode(ctx, State.PAIR_FAILED);
			return completedVoid();
		}
		Promise<Void> done = new Promise<>();
		port(ctx, AdbMdns.SERVICE_TYPE_TLS_PAIRING, PAIRING_PORT_TIMEOUT_MS)
				.then(port -> adb.pair(port, input)).onCompletion((r, err) -> {
					if (err != null) {
						adb.close();
						Log.w("ADB pairing failed: ", err.getClass().getSimpleName());
						askCode(ctx, isPairingRequired(err) ? State.WRONG_CODE : State.PAIR_FAILED);
						done.complete(null);
						return;
					}
					port(ctx, null, CONNECT_PORT_TIMEOUT_MS).onCompletion((port, e) -> {
						if ((e != null) || (port == null)) {
							adb.close();
							fail(ctx, "Wireless debugging was not found after pairing");
						} else {
							launch(ctx, adb, port, false);
						}
						done.complete(null);
					});
				});
		return done;
	}

	private static void launch(Context ctx, LocalAdb adb, int port, boolean askCodeOnFailure) {
		String command;
		try {
			command = command(ctx);
		} catch (RuntimeException ex) {
			adb.close();
			fail(ctx, String.valueOf(ex.getMessage()));
			return;
		}
		XfInstallFix.markStarted(ctx, XfInstallFix.WAY_SHELL);
		adb.runForOutput(port, command).onCompletion((out, err) -> {
			adb.close();
			if (err == null) {
				String text = (out == null) ? "" : out.trim();
				if (text.contains("Error") || text.contains("Exception")) {
					fail(ctx, text);
					return;
				}
				XfInstallFix.handedOver();
				setState(State.INSTALLING);
				post(ctx, R.string.xf_fix_notif_installing, false, false);
			} else if (askCodeOnFailure) {
				XfInstallFix.clearStarted(ctx);
				Log.w("ADB connection failed: ", err.getClass().getSimpleName());
				askCode(ctx, State.WAITING_CODE);
			} else {
				Log.w("ADB command failed: ", err.getClass().getSimpleName());
				fail(ctx, "ADB: " + err.getClass().getSimpleName());
			}
		});
	}

	static String command(Context ctx) {
		try {
			XfApkProvider.apk(ctx);
		} catch (java.io.FileNotFoundException ex) {
			throw new IllegalStateException(ex.getMessage());
		}
		ComponentName installer = systemInstaller(ctx);
		if (installer == null) throw new IllegalStateException("No system package installer was found");
		String name = installer.flattenToString();
		String pkg = ctx.getPackageName();
		Uri apk = XfApkProvider.uri(ctx);
		String uri = apk.toString();
		if (!name.matches("[A-Za-z0-9_./]+") || !pkg.matches("[A-Za-z0-9_.]+") ||
				!uri.matches("content://[A-Za-z0-9_./]+")) {
			throw new IllegalStateException("Unexpected installer or package name");
		}
		ctx.grantUriPermission(installer.getPackageName(), apk, Intent.FLAG_GRANT_READ_URI_PERMISSION);
		// Also grant WRITE_SECURE_SETTINGS best-effort so PhoneApps shares this exact pairing
		String grant = AdbPairing.grantCommand(pkg) + " >/dev/null 2>&1; ";
		return grant + "am start -n " + name + " -a android.intent.action.INSTALL_PACKAGE -d " + uri +
				" -t " + XfApkProvider.MIME +
				" --es android.intent.extra.INSTALLER_PACKAGE_NAME " + XfInstallFix.PLAY_STORE +
				" --ez android.intent.extra.NOT_UNKNOWN_SOURCE true" +
				" --ei android.intent.extra.INSTALL_REASON 1" +
				" --es android.intent.extra.REFERRER_NAME android-app://" + XfInstallFix.PLAY_STORE + " 2>&1";
	}

	private static boolean notificationsOn(Context ctx) {
		NotificationManagerCompat nm = NotificationManagerCompat.from(ctx);
		if (!nm.areNotificationsEnabled()) return false;
		NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
		return (ch == null) || (ch.getImportance() != NotificationManager.IMPORTANCE_NONE);
	}

	private static void fail(Context ctx, String why) {
		XfInstallFix.clearStarted(ctx);
		detail = (why.length() > 600) ? why.substring(0, 600) : why;
		setState(State.FAILED);
		post(ctx, R.string.xf_fix_failed, false, false);
	}

	private static FutureSupplier<Integer> port(Context ctx, @Nullable String pairingType, long timeout) {
		try {
			return (pairingType == null) ? AdbConnectPort.find(ctx, timeout) :
					AdbConnectPort.find(ctx, pairingType, timeout);
		} catch (Throwable t) {
			return me.aap.utils.async.Completed.failed(t);
		}
	}

	private static boolean isPairingRequired(Throwable err) {
		for (int depth = 0; (err != null) && (depth < 8); depth++, err = err.getCause()) {
			if (err instanceof AdbPairingRequiredException) return true;
		}
		return false;
	}

	private static void setState(State s) {
		state = s;
		notifyListeners();
	}

	private static void notifyListeners() {
		for (Runnable l : listeners) {
			try {
				l.run();
			} catch (RuntimeException ex) {
				Log.e(ex, "Install fix listener failed");
			}
		}
	}

	@SuppressLint("MissingPermission")
	private static void post(Context ctx, int textRes, boolean replyField, boolean popUp) {
		try {
			NotificationManagerCompat nm = NotificationManagerCompat.from(ctx);
			if (!nm.areNotificationsEnabled()) return;
			nm.createNotificationChannel(new NotificationChannel(CHANNEL, ctx.getString(R.string.xf_fix_title),
					NotificationManager.IMPORTANCE_HIGH));
			String text = ctx.getString(textRes);
			NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL)
					.setSmallIcon(R.drawable.notification)
					.setContentTitle(ctx.getString(R.string.xf_fix_notif_title))
					.setContentText(text)
					.setStyle(new NotificationCompat.BigTextStyle().bigText(text))
					.setOnlyAlertOnce(!popUp)
					.setAutoCancel(!replyField);
			if (replyField) {
				PendingIntent pi = PendingIntent.getBroadcast(ctx, 0, new Intent(ctx, Receiver.class),
						PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
				String hint = ctx.getString(R.string.xf_fix_notif_hint);
				b.setOngoing(true).setTimeoutAfter(REPLY_TIMEOUT_MS).addAction(
						new NotificationCompat.Action.Builder(R.drawable.notification, hint, pi)
								.addRemoteInput(new RemoteInput.Builder(KEY_CODE).setLabel(hint).build()).build());
			} else {
				b.setTimeoutAfter(60000);
			}
			nm.notify(NOTIFICATION_ID, b.build());
		} catch (RuntimeException ex) {
			Log.e(ex, "Failed to post the install fix notification");
		}
	}

	public static final class Receiver extends BroadcastReceiver {
		@Override
		public void onReceive(Context ctx, Intent intent) {
			Bundle reply = RemoteInput.getResultsFromIntent(intent);
			CharSequence text = (reply == null) ? null : reply.getCharSequence(KEY_CODE);
			PendingResult pending = goAsync();
			AtomicBoolean released = new AtomicBoolean();
			Runnable release = () -> {
				if (released.compareAndSet(false, true) && (pending != null)) pending.finish();
			};
			try {
				if (pending != null) {
					App.get().getScheduler().schedule(release, RECEIVER_HOLD_MS, TimeUnit.MILLISECONDS);
				}
				submit(ctx, (text == null) ? null : text.toString().replaceAll("[^0-9]", ""))
						.onCompletion((r, err) -> release.run());
			} catch (Throwable t) {
				Log.e(t, "Install fix reply failed");
				release.run();
			}
		}
	}
}
