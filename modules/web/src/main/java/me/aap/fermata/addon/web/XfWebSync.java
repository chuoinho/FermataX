package me.aap.fermata.addon.web;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import me.aap.fermata.FermataApplication;
import me.aap.fermata.addon.AddonManager;
import me.aap.fermata.addon.web.yt.XfMicRecorder;
import me.aap.fermata.addon.web.yt.YoutubeAddon;
import me.aap.fermata.addon.web.yt.YoutubeWebView;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.utils.log.Log;

/**
 * Coordinates Web Browser start page (multi-tab + bookmarks), car-screen {@code <select>} dropdown
 * modal injection ({@code assets/xf-select.js}), MSE DRM timestamp shifting
 * ({@code assets/xf-mse-shift.js}), and A/V video delay sync ({@code assets/xf-video-delay.js}).
 */
public final class XfWebSync {
	private static final String PREFS = "xf_sync";
	private static final int MAX_ARG = 32;
	private static final int MAX_LOG = 400;
	private static final long STATE_GAP_MS = 500;
	private static String script;
	private static String selectScript;
	private static String shiftScript;
	private static long stateAt;

	private XfWebSync() {
	}

	public static final String START_URL = "https://xf.invalid/start";

	public static boolean isStartPage(String url) {
		return (url != null) && (url.equals(START_URL) || url.startsWith(START_URL + "?") ||
				url.startsWith(START_URL + "#"));
	}

	static WebResourceResponse startPage(WebView view, WebResourceRequest request) {
		if (!request.isForMainFrame() || !isStartPage(request.getUrl().toString()) ||
				(view == null) || (view.getClass() != FermataWebView.class)) return null;
		WebBrowserAddon addon = AddonManager.get().getAddon(WebBrowserAddon.class);
		Map<String, String> all = (addon == null) ? Collections.emptyMap() : addon.getBookmarks();
		byte[] html = startHtml(all).getBytes(StandardCharsets.UTF_8);
		Map<String, String> h = new HashMap<>();
		h.put("Cache-Control", "no-store");
		return new WebResourceResponse("text/html", "UTF-8", 200, "OK", h,
				new ByteArrayInputStream(html));
	}

	static String startHtml(Map<String, String> bookmarks) {
		return startHtml(bookmarks, XfWebTabs.list(), XfWebTabs.current());
	}

	static String startHtml(Map<String, String> bookmarks, List<XfWebTabs.Tab> tabs, int current) {
		StringBuilder b = new StringBuilder(4096 + (bookmarks.size() + tabs.size()) * 256);
		b.append("<!doctype html><html><head><meta charset=\"utf-8\">")
				.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
				.append("<title>Start</title><style>")
				.append("html,body{margin:0;background:#18191c;color:#e8eaed;font:500 20px/1.3 sans-serif}")
				.append("h2{margin:18px 22px 0;font-size:17px;font-weight:600;opacity:.65}")
				.append("main{padding:12px 20px 20px;display:grid;gap:14px;")
				.append("grid-template-columns:repeat(auto-fill,minmax(240px,1fr))}")
				.append(".t{position:relative;display:flex}")
				.append(".t>a.o{flex:1;padding-right:64px}")
				.append("a{display:flex;flex-direction:column;justify-content:center;min-height:96px;")
				.append("padding:14px 18px;border-radius:16px;background:#2a2c31;color:inherit;")
				.append("text-decoration:none;overflow:hidden;box-sizing:border-box}")
				.append("a.o{background:#26324a}a.o.c{outline:2px solid #8ab4f8}")
				.append("a.x{position:absolute;right:6px;top:50%;transform:translateY(-50%);min-height:0;")
				.append("width:52px;height:52px;padding:0;align-items:center;border-radius:26px;")
				.append("background:rgba(255,255,255,.12);font-size:26px}")
				.append("a:active,a:focus{background:#3c4049;outline:2px solid #8ab4f8}")
				.append(".n{overflow:hidden;text-overflow:ellipsis;display:-webkit-box;")
				.append("-webkit-line-clamp:2;-webkit-box-orient:vertical}")
				.append(".h{margin-top:6px;font-size:15px;opacity:.6;white-space:nowrap;overflow:hidden;")
				.append("text-overflow:ellipsis}")
				.append(".e{padding:12px 24px 24px;font-size:19px;opacity:.75;max-width:720px}")
				.append("</style></head><body>");
		if (!tabs.isEmpty()) {
			b.append("<h2>Open pages</h2><main>");
			for (int i = tabs.size() - 1; i >= 0; i--) {
				XfWebTabs.Tab t = tabs.get(i);
				String name = t.title.isEmpty() ? t.url : t.title;
				b.append("<div class=\"t\"><a class=\"o").append((i == current) ? " c" : "")
						.append("\" href=\"https://xf.invalid/tab?i=").append(i).append("\">")
						.append("<span class=\"n\">").append(html(name)).append("</span><span class=\"h\">")
						.append(html(host(t.url))).append("</span></a>")
						.append("<a class=\"x\" aria-label=\"Close\" href=\"https://xf.invalid/close?i=")
						.append(i).append("\">×</a></div>");
			}
			b.append("</main>");
		}
		b.append("<h2>Bookmarks</h2>");
		int n = 0;
		StringBuilder tiles = new StringBuilder();
		for (Map.Entry<String, String> e : bookmarks.entrySet()) {
			String url = e.getKey();
			if ((url == null) || !(url.startsWith("https://") || url.startsWith("http://"))) continue;
			String name = e.getValue();
			if ((name == null) || name.trim().isEmpty()) name = url;
			tiles.append("<a href=\"").append(html(url)).append("\"><span class=\"n\">")
					.append(html(name.trim())).append("</span><span class=\"h\">").append(html(host(url)))
					.append("</span></a>");
			n++;
		}
		if (n == 0) {
			b.append("<div class=\"e\">No bookmarks yet. Open a page, tap the bookmark button ")
					.append("in the top bar and choose “Bookmark this page”.</div>");
		} else {
			b.append("<main>").append(tiles).append("</main>");
		}
		return b.append("</body></html>").toString();
	}

	private static String host(String url) {
		try {
			String h = Uri.parse(url).getHost();
			if (h != null) return h.startsWith("www.") ? h.substring(4) : h;
		} catch (RuntimeException ignore) {
		}
		return url;
	}

	private static String html(String s) {
		StringBuilder b = new StringBuilder(s.length() + 16);
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			switch (c) {
				case '<' -> b.append("&lt;");
				case '>' -> b.append("&gt;");
				case '&' -> b.append("&amp;");
				case '"' -> b.append("&quot;");
				case '\'' -> b.append("&#39;");
				default -> b.append(c);
			}
		}
		return b.toString();
	}

	/** "phone": not on the car screen; "usb": Android Auto over cable; "wifi": wireless AA. */
	public static String connection(Context context) {
		try {
			if (!MainActivityDelegate.get(context).isCarActivity()) return "phone";
			Context ctx = context.getApplicationContext();
			UsbManager usb = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
			UsbAccessory[] acc = (usb != null) ? usb.getAccessoryList() : null;
			if ((acc != null) && (acc.length > 0)) return "usb";
			Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
			int plugged = (bat != null) ? bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) : 0;
			if ((plugged == BatteryManager.BATTERY_PLUGGED_USB) ||
					(plugged == BatteryManager.BATTERY_PLUGGED_AC)) return "usb";
			return "wifi";
		} catch (Throwable ex) {
			Log.d(ex, "A/V sync connection type");
			return "wifi";
		}
	}

	private static boolean isBrowser(FermataWebView v) {
		return (v != null) && (v.getClass() == FermataWebView.class);
	}

	private static boolean onCar(FermataWebView v) {
		try {
			return MainActivityDelegate.get(v.getContext()).isCarActivity();
		} catch (RuntimeException ex) {
			return false;
		}
	}

	private static boolean active(FermataWebView v) {
		return isBrowser(v) && v.isShown() && onCar(v);
	}

	private static boolean syncEnabled() {
		try {
			YoutubeAddon yt = AddonManager.get().getAddon(YoutubeAddon.class);
			if (yt != null) return yt.xfAvSyncEnabled();
			WebBrowserAddon wb = AddonManager.get().getAddon(WebBrowserAddon.class);
			return (wb == null) || wb.xfAvSyncEnabled();
		} catch (RuntimeException ex) {
			return true;
		}
	}

	static void pageLoaded(FermataWebView v) {
		if (isBrowser(v)) {
			XfWebTabs.pageLoaded(v.getUrl(), v.getTitle());
			WebToolBarMediator.xfTabsChanged(v);
		}
		if ((v == null) || !onCar(v)) return;
		// Inject custom in-page <select> modal on car screen for Web Browser and generic web addons
		if (!(v instanceof YoutubeWebView)) {
			if (selectScript == null) selectScript = asset(v.getContext(), "xf-select.js");
			if (selectScript != null) v.evaluateJavascript(selectScript, null);
		}
		if (!isBrowser(v) || !syncEnabled() || isStartPage(v.getUrl())) return;
		String conn = connection(v.getContext());
		if (!"usb".equals(conn) && !"wifi".equals(conn)) return;
		String js = script(v.getContext());
		if (js == null) return;
		v.evaluateJavascript("window.__xfWeb=true;window.__xfConn='" + conn + "';window.__xfBadge=" +
				badge() + ";window.__xfBadgePos='" + badgePos(true) + "';window.__xfSeed=" + seed(conn) +
				";" + js, null);
	}

	static void installShift(FermataWebView v, boolean car) {
		if (!car || !isBrowser(v) || !syncEnabled()) return;
		if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
		if (shiftScript == null) shiftScript = asset(v.getContext(), "xf-mse-shift.js");
		if (shiftScript == null) return;
		try {
			WebViewCompat.addDocumentStartJavaScript(v, shiftScript, Collections.singleton("*"));
		} catch (RuntimeException ex) {
			Log.w(ex, "MSE shift script");
		}
	}

	static int shiftMs(FermataWebView v) {
		if (!isBrowser(v) || !onCar(v) || !syncEnabled()) return -1;
		String conn = connection(v.getContext());
		if (!"usb".equals(conn) && !"wifi".equals(conn)) return -1;
		SharedPreferences p = prefs();
		if (!p.contains("d_" + conn)) return -1;
		return Math.max(0, Math.min(3000, p.getInt("d_" + conn, 0)));
	}

	private static String script(Context ctx) {
		if (script == null) script = asset(ctx, "xf-video-delay.js");
		return script;
	}

	private static String asset(Context ctx, String name) {
		try (InputStream in = ctx.getAssets().open(name)) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
			return out.toString("UTF-8");
		} catch (IOException ex) {
			Log.e(ex, "Failed to load " + name);
			return null;
		}
	}

	private static boolean badge() {
		try {
			YoutubeAddon yt = AddonManager.get().getAddon(YoutubeAddon.class);
			return (yt == null) || yt.xfSyncBadge();
		} catch (RuntimeException ex) {
			return true;
		}
	}

	public static String badgePos(boolean web) {
		try {
			YoutubeAddon yt = AddonManager.get().getAddon(YoutubeAddon.class);
			return (yt == null) ? "0,0" : yt.xfBadgePos(web);
		} catch (RuntimeException ex) {
			return "0,0";
		}
	}

	static void saveBadgePos(FermataWebView v, String data) {
		boolean web;
		if (isBrowser(v)) web = true;
		else if (v instanceof YoutubeWebView) web = false;
		else return;
		try {
			YoutubeAddon yt = AddonManager.get().getAddon(YoutubeAddon.class);
			if (yt != null) yt.xfSetBadgePos(web, data);
		} catch (RuntimeException ex) {
			Log.w(ex, "A/V sync badge position");
		}
	}

	private static SharedPreferences prefs() {
		return FermataApplication.get().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
	}

	private static String seed(String conn) {
		SharedPreferences p = prefs();
		Integer k = p.contains("k_" + conn) ? Integer.valueOf(p.getInt("k_" + conn, 0)) : null;
		for (String c : new String[]{"usb", "wifi", "phone"}) {
			if ((k == null) && p.contains("k_" + c)) k = p.getInt("k_" + c, 0);
		}
		String ks = (k != null) ? "k:" + k : "";
		if (!p.contains("d_" + conn)) return ks.isEmpty() ? "null" : "{" + ks + "}";
		return "{d:" + p.getInt("d_" + conn, 0) + ",o:" + p.getInt("o_" + conn, 0) +
				(ks.isEmpty() ? "" : "," + ks) + "}";
	}

	public static void saveState(String data, String conn) {
		if ((data == null) || (data.length() > MAX_ARG) || (conn == null)) return;
		if (!"usb".equals(conn) && !"wifi".equals(conn) && !"phone".equals(conn)) return;
		long now = SystemClock.elapsedRealtime();
		if (now - stateAt < STATE_GAP_MS) return;
		String[] s = data.split(";", 5);
		if (((s.length != 3) && (s.length != 4)) || !conn.equals(s[0])) return;
		try {
			int d = Integer.parseInt(s[1]);
			int o = Integer.parseInt(s[2]);
			if ((d < 0) || (d > 3000) || (o < -500) || (o > 500)) return;
			Integer c = (s.length == 4) ? Integer.valueOf(Integer.parseInt(s[3])) : null;
			if ((c != null) && ((c < -500) || (c > 500))) return;
			SharedPreferences p = prefs();
			if (p.contains("d_" + conn) && (p.getInt("d_" + conn, 0) == d) && (p.getInt("o_" + conn, 0) == o) &&
					((c == null) || (p.contains("k_" + conn) && (p.getInt("k_" + conn, 0) == c))))
				return;
			stateAt = now;
			SharedPreferences.Editor e = p.edit().putInt("d_" + conn, d).putInt("o_" + conn, o);
			if (c != null) e.putInt("k_" + conn, c);
			e.apply();
		} catch (NumberFormatException ignore) {
		}
	}

	static void saveState(FermataWebView v, String data) {
		if (active(v)) saveState(data, connection(v.getContext()));
	}

	static void log(FermataWebView v, String data) {
		if ((data != null) && (data.length() <= MAX_LOG) && active(v)) {
			Log.i("xfSync web: ", data);
		}
	}

	static void mic(FermataWebView v, String data) {
		if ((data == null) || (data.length() > MAX_ARG) || !active(v) || !syncEnabled()) return;
		Context ctx = v.getContext();
		AudioManager am = (AudioManager) ctx.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
		if ((am == null) || !am.isMusicActive()) {
			Log.i("xfSync web: microphone skipped, no sound playing");
			XfMicRecorder.refuse(v, "no sound playing");
			return;
		}
		int sep = data.indexOf(';');
		String url = v.getUrl();
		XfMicRecorder.record(v, (sep >= 0) ? data.substring(0, sep) : data,
				() -> active(v) && Objects.equals(url, v.getUrl()));
	}
}
