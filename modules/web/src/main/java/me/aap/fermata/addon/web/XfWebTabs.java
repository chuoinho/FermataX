package me.aap.fermata.addon.web;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import me.aap.fermata.FermataApplication;

/**
 * Lightweight multi-tab state (up to {@link #MAX} open pages) for the Web browser, rendered on the
 * start page above bookmarks and surfaced via the {@code [N]} toolbar counter.
 */
public final class XfWebTabs {
	static final int MAX = 8;
	private static final String PREFS = "xf_web_tabs";
	private static final Object lock = new Object();
	private static List<Tab> tabs;
	private static int current = -1;

	private XfWebTabs() {
	}

	static final class Tab {
		final String url;
		final String title;

		Tab(String url, String title) {
			this.url = url;
			this.title = title;
		}
	}

	private static List<Tab> tabs() {
		if (tabs == null) {
			tabs = new ArrayList<>();
			try {
				JSONArray a = new JSONArray(prefs().getString("tabs", "[]"));
				for (int i = 0; (i < a.length()) && (tabs.size() < MAX); i++) {
					JSONObject o = a.getJSONObject(i);
					String url = o.optString("u", "");
					if (isWeb(url)) tabs.add(new Tab(url, o.optString("t", "")));
				}
			} catch (Exception ignore) {
			}
		}
		return tabs;
	}

	private static SharedPreferences prefs() {
		return FermataApplication.get().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
	}

	private static void save() {
		JSONArray a = new JSONArray();
		try {
			for (Tab t : tabs()) a.put(new JSONObject().put("u", t.url).put("t", t.title));
		} catch (Exception ignore) {
		}
		prefs().edit().putString("tabs", a.toString()).apply();
	}

	static boolean isWeb(String url) {
		return (url != null) && (url.startsWith("https://") || url.startsWith("http://")) &&
				!XfWebSync.isStartPage(url) && !url.startsWith("https://xf.invalid/");
	}

	static List<Tab> list() {
		synchronized (lock) {
			try {
				return new ArrayList<>(tabs());
			} catch (Throwable ex) {
				return List.of();
			}
		}
	}

	static int current() {
		synchronized (lock) {
			return current;
		}
	}

	static void pageLoaded(String url, String title) {
		synchronized (lock) {
			if (XfWebSync.isStartPage(url)) {
				current = -1;
				return;
			}
			if (!isWeb(url)) return;
			String t = (title == null) ? "" : title.trim();
			if (t.length() > 80) t = t.substring(0, 80) + "…";
			List<Tab> l = tabs();
			if ((current < 0) || (current >= l.size())) {
				for (int i = 0; i < l.size(); i++) {
					if (l.get(i).url.equals(url)) {
						current = i;
						l.set(i, new Tab(url, t.isEmpty() ? l.get(i).title : t));
						save();
						return;
					}
				}
				if (l.size() >= MAX) l.remove(0);
				l.add(new Tab(url, t));
				current = l.size() - 1;
			} else {
				Tab old = l.get(current);
				l.set(current, new Tab(url, (t.isEmpty() && old.url.equals(url)) ? old.title : t));
			}
			save();
		}
	}

	static void titleChanged(String url, String title) {
		if ((title == null) || title.trim().isEmpty()) return;
		synchronized (lock) {
			List<Tab> l = tabs();
			if ((current < 0) || (current >= l.size()) || !l.get(current).url.equals(url)) return;
			String t = title.trim();
			if (t.length() > 80) t = t.substring(0, 80) + "…";
			if (t.equals(l.get(current).title)) return;
			l.set(current, new Tab(url, t));
			save();
		}
	}

	static boolean navigation(WebView view, WebResourceRequest request) {
		Uri u = request.getUrl();
		if (!"xf.invalid".equals(u.getHost())) return false;
		String path = u.getPath();
		if (!"/tab".equals(path) && !"/close".equals(path)) return false;
		if (!(view instanceof FermataWebView v) || (view.getClass() != FermataWebView.class) ||
				!XfWebSync.isStartPage(view.getUrl())) return true;
		int i;
		try {
			i = Integer.parseInt(u.getQueryParameter("i"));
		} catch (Exception ex) {
			return true;
		}
		String open = null;
		synchronized (lock) {
			List<Tab> l = tabs();
			if ((i < 0) || (i >= l.size())) return true;
			if ("/tab".equals(path)) {
				current = i;
				open = l.get(i).url;
			} else {
				l.remove(i);
				current = -1;
				save();
			}
		}
		String url = open;
		if (url != null) v.post(() -> v.loadUserUrl(url));
		else v.post(v::reload);
		return true;
	}
}
