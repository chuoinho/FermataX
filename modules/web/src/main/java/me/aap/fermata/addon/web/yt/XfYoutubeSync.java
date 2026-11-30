package me.aap.fermata.addon.web.yt;

import static me.aap.fermata.addon.web.FermataJsInterface.JS_EVENT;
import static me.aap.fermata.addon.web.yt.YoutubeJsInterface.JS_VIDEO_QUALITIES;

import android.content.Context;
import android.icu.util.ULocale;
import android.os.Handler;
import android.os.LocaleList;
import android.os.Looper;
import android.telephony.TelephonyManager;
import android.webkit.ValueCallback;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;

import me.aap.fermata.addon.web.XfWebSync;
import me.aap.fermata.ui.activity.FermataActivity;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.async.Promise;
import me.aap.utils.log.Log;
import me.aap.utils.pref.PreferenceStore;

/**
 * Per-WebView coordinator for YouTube A/V delay sync, car WebView lifecycle cleanup, and
 * fullscreen player menu bridge ({@code assets/xf-video-delay.js}).
 */
final class XfYoutubeSync {
	private static final int STATE_LOOP = 1;
	private static final int STATE_HAS_DRC = 2;
	private static final int STATE_DRC = 4;

	private static String videoDelayJs;
	private static WeakReference<XfYoutubeSync> carRef;

	final YoutubeWebView web;
	private FermataActivity carHost;
	private boolean destroyed;
	private int playerState;
	private int listRequest;
	private boolean testOn;

	XfYoutubeSync(YoutubeWebView web) {
		this.web = web;
	}

	@Nullable
	static XfYoutubeSync carWeb() {
		WeakReference<XfYoutubeSync> r = carRef;
		XfYoutubeSync s = (r != null) ? r.get() : null;
		if ((s == null) || s.destroyed || !s.web.isAttachedToWindow()) return null;
		FermataActivity host = s.carHost;
		return ((host == null) || host.isDestroyed()) ? null : s;
	}

	void onAttached() {
		try {
			MainActivityDelegate a = MainActivityDelegate.get(web.getContext());
			carHost = a.isCarActivity() ? a.getAppActivity() : null;
		} catch (RuntimeException ignored) {
		}
		if (carHost != null) carRef = new WeakReference<>(this);
	}

	void onDetached() {
		if (carHost != null) {
			new Handler(Looper.getMainLooper()).postDelayed(this::destroyIfCarGone, 2000);
		}
	}

	private void destroyIfCarGone() {
		FermataActivity host = carHost;
		if (destroyed || web.isAttachedToWindow() || (host == null) || !host.isDestroyed()) return;
		Log.i("Destroying detached car YoutubeWebView of a destroyed car activity");
		web.destroy();
	}

	boolean markDestroyed() {
		if (destroyed) return false;
		destroyed = true;
		return true;
	}

	String connection() {
		return XfWebSync.connection(web.getContext());
	}

	void onPreferenceChanged(List<PreferenceStore.Pref<?>> prefs) {
		YoutubeAddon addon = web.getAddon();
		if (addon.xfMaxQualityChanged(prefs) && addon.autoHighestQuality()) {
			web.setHighestVideoQuality();
		}
		if (addon.xfAvSyncChanged(prefs)) {
			if (addon.xfAvSyncEnabled()) {
				inject();
			} else {
				web.evaluateJavascript("window.__xfBadge=false;window.__xfDelay&&(window.__xfDelay.auto(false),window.__xfDelay.set(0),window.__xfDelay.attach());", null);
			}
		}
		if (addon.xfSyncBadgeChanged(prefs)) {
			web.evaluateJavascript("window.__xfBadge=" + (addon.xfAvSyncEnabled() && addon.xfSyncBadge()) +
					";window.__xfDelay&&window.__xfDelay.attach();", null);
		}
		if (addon.xfBadgePosChanged(prefs)) {
			web.evaluateJavascript("window.__xfBadgePos='" + addon.xfBadgePos(false) + "';", null);
		}
		if (addon.xfCamCorrChanged(prefs)) applyCamCorr();
	}

	void inject() {
		if (videoDelayJs == null) {
			try (InputStream in = web.getContext().getAssets().open("xf-video-delay.js")) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				byte[] buf = new byte[8192];
				for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
				videoDelayJs = out.toString("UTF-8");
			} catch (IOException ex) {
				Log.e(ex, "Failed to load xf-video-delay.js");
				return;
			}
		}
		YoutubeAddon addon = web.getAddon();
		String conn = connection();
		boolean syncOn = addon.xfAvSyncEnabled();
		String activeConn = syncOn ? conn : "phone";
		boolean badge = syncOn && !"phone".equals(conn) && addon.xfSyncBadge();
		web.evaluateJavascript("window.__xfConn='" + activeConn + "';window.__xfBadge=" + badge +
				";window.__xfBadgePos='" + addon.xfBadgePos(false) + "';" + videoDelayJs, null);
		if (!"phone".equals(conn)) {
			carRef = new WeakReference<>(this);
		}
	}

	void wizardState(ValueCallback<Integer> cb) {
		web.evaluateJavascript("(function(){var d=window.__xfDelay;if(!d||!d.autoInfo)return -1;var i=d.autoInfo();" +
				"return Math.min(99,i.votes.length)+(i.ramping?100:0)+(d.testOn&&d.testOn()?1000:0);})()", v -> {
			int n;
			try {
				n = Integer.parseInt(v);
			} catch (NumberFormatException | NullPointerException ex) {
				n = -1;
			}
			cb.onReceiveValue(n);
		});
	}

	void hint(String text) {
		web.evaluateJavascript("window.__xfDelay&&window.__xfDelay.hint&&window.__xfDelay.hint(" +
				JSONObject.quote(text) + ",20000)", null);
	}

	FutureSupplier<String> captionTracks() {
		JSONArray langs = new JSONArray();
		LocaleList locales = LocaleList.getDefault();
		for (int i = 0; i < locales.size(); i++) {
			String lang = locales.get(i).getLanguage();
			if (!lang.isEmpty()) langs.put(lang);
		}
		String country = simCountry();
		if (!country.isEmpty()) {
			String lang = ULocale.addLikelySubtags(new ULocale("und", country)).getLanguage();
			if (!lang.isEmpty() && !"und".equals(lang)) langs.put(lang);
		}
		return playerList("ccList(" + langs + ",d)");
	}

	private String simCountry() {
		try {
			TelephonyManager tm = (TelephonyManager)
					web.getContext().getApplicationContext().getSystemService(Context.TELEPHONY_SERVICE);
			if (tm == null) return "";
			String c = tm.getSimCountryIso();
			if ((c == null) || c.isEmpty()) c = tm.getNetworkCountryIso();
			return (c == null) ? "" : c.toUpperCase(Locale.ROOT);
		} catch (RuntimeException err) {
			return "";
		}
	}

	FutureSupplier<String> audioTracks() {
		return playerList("auList(d)");
	}

	private FutureSupplier<String> playerList(String call) {
		Promise<String> p = web.newQualityListPromise();
		int id = ++listRequest;
		web.evaluateJavascript("(function(){window.__xfList=" + id + ";var d=function(r){" +
				"if(window.__xfList!==" + id + ")return;" + JS_EVENT + "(" + JS_VIDEO_QUALITIES +
				",r||'');};var x=window.__xfDelay;if(x&&x.ccList)x." + call + ";else d('');})()", null);
		return p;
	}

	void setCaptionTrack(int index) {
		web.evaluateJavascript("window.__xfDelay&&window.__xfDelay.ccSet&&window.__xfDelay.ccSet(" +
				index + ")", null);
	}

	void setAudioTrack(int index) {
		web.evaluateJavascript("window.__xfDelay&&window.__xfDelay.auSet&&window.__xfDelay.auSet(" +
				index + ")", null);
	}

	void refreshPlayerState() {
		web.evaluateJavascript("(window.__xfDelay&&window.__xfDelay.playerState)?" +
				"window.__xfDelay.playerState():0", value -> {
			try {
				playerState = Integer.parseInt(value);
			} catch (NumberFormatException | NullPointerException ex) {
				playerState = 0;
			}
		});
		web.evaluateJavascript("!!(window.__xfDelay&&window.__xfDelay.testOn&&window.__xfDelay.testOn())",
				value -> testOn = "true".equals(value));
	}

	boolean syncTestOn() {
		return testOn;
	}

	void setSyncTest(boolean on) {
		testOn = on;
		web.evaluateJavascript("window.__xfDelay&&window.__xfDelay.syncTest&&window.__xfDelay.syncTest(" +
				on + ")", null);
	}

	private void applyCamCorr() {
		if ("phone".equals(connection())) return;
		int ms = web.getAddon().xfTakeCamCorr();
		if (ms == 0) return;
		web.evaluateJavascript("window.__xfDelay&&window.__xfDelay.camCorr&&window.__xfDelay.camCorr(" + ms + ")", null);
	}

	boolean loop() {
		return (playerState & STATE_LOOP) != 0;
	}

	boolean hasStableVolume() {
		return (playerState & STATE_HAS_DRC) != 0;
	}

	boolean stableVolume() {
		return (playerState & STATE_DRC) != 0;
	}

	void setLoop(boolean on) {
		playerState = on ? (playerState | STATE_LOOP) : (playerState & ~STATE_LOOP);
		web.evaluateJavascript("window.__xfDelay&&window.__xfDelay.setLoop&&window.__xfDelay.setLoop(" +
				on + ")", null);
	}

	void setStableVolume(boolean on) {
		playerState = on ? (playerState | STATE_DRC) : (playerState & ~STATE_DRC);
		web.evaluateJavascript("window.__xfDelay&&window.__xfDelay.setDrc&&window.__xfDelay.setDrc(" +
				on + ")", null);
	}
}
