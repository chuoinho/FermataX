package me.aap.fermata.addon.web;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.IdRes;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.lang.ref.WeakReference;

import me.aap.fermata.FermataApplication;
import me.aap.fermata.addon.AddonInfo;
import me.aap.fermata.addon.AutomotiveShutdownParticipant;
import me.aap.fermata.addon.FermataAddon;
import me.aap.fermata.addon.FermataFragmentAddon;
import me.aap.fermata.addon.VoiceSearchAddon;
import me.aap.fermata.addon.external.ExternalPlaybackHandler;
import me.aap.fermata.addon.external.ExternalPlaybackRequest;
import me.aap.fermata.addon.external.ExternalPlaybackTargetKind;
import me.aap.fermata.media.lib.DefaultMediaLib;
import me.aap.fermata.media.lib.MediaLib.PlayableItem;
import me.aap.fermata.media.engine.MediaEngine;
import me.aap.fermata.ui.activity.MainActivity;
import me.aap.fermata.ui.activity.MainActivityPrefs;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.utils.app.App;
import me.aap.utils.async.Completed;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.function.BooleanSupplier;
import me.aap.utils.function.IntSupplier;
import me.aap.utils.function.Supplier;
import me.aap.utils.misc.ChangeableCondition;
import me.aap.utils.pref.PreferenceSet;
import me.aap.utils.pref.PreferenceStore;
import me.aap.utils.pref.SharedPreferenceStore;
import me.aap.utils.text.TextUtils;
import me.aap.utils.ui.fragment.ActivityFragment;
import me.aap.utils.ui.activity.ActivityDelegate;
import me.aap.utils.log.Log;

/**
 * @author Andrey Pavlenko
 */
@Keep
@SuppressWarnings("unused")
public class WebBrowserAddon implements FermataFragmentAddon, SharedPreferenceStore, VoiceSearchAddon,
		ExternalPlaybackHandler, WebExternalMediaEngine.Host, AutomotiveShutdownParticipant {
	@NonNull
	private static final AddonInfo info = FermataAddon.findAddonInfo(WebBrowserAddon.class.getName());
	public static final int DARK_MODE_DISABLED = 0;
	public static final int DARK_MODE_ENABLED = 1;
	public static final int DARK_MODE_AUTO = 2;
	private static final Pref<IntSupplier> DARK_MODE = Pref.i("DARK_MODE", DARK_MODE_AUTO);
	private static final Pref<Supplier<String>> USER_AGENT = Pref.s("USER_AGENT",
			"Mozilla/5.0 (Linux; Android {ANDROID_VERSION}) " +
					"AppleWebKit/{WEBKIT_VERSION} (KHTML, like Gecko) " +
					"Chrome/{CHROME_VERSION} Mobile Safari/{WEBKIT_VERSION}");
	private static final Pref<Supplier<String>> USER_AGENT_DESKTOP = Pref.s("USER_AGENT_DESKTOP",
			"Mozilla/5.0 (X11; Linux x86_64) " +
					"AppleWebKit/{WEBKIT_VERSION} (KHTML, like Gecko) " +
					"Chrome/{CHROME_VERSION} Safari/{WEBKIT_VERSION}");
	private static final Pref<BooleanSupplier> DESKTOP_VERSION = Pref.b("DESKTOP_VERSION", false);
	private static final Pref<BooleanSupplier> XF_AV_SYNC = Pref.b("XF_AV_SYNC", true);
	private static final Pref<BooleanSupplier> WEB_OPEN_ON_START = Pref.b("WEB_OPEN_ON_START", false);
	private static final Pref<Supplier<String[]>> BOOKMARKS = Pref.sa("BOOKMARKS");
	private final SharedPreferences prefs;
	private final Pref<Supplier<String>> lastUrl;
	private boolean ignorePrefChange;
	private WebExternalMediaEngine externalEngine;
	private WebBrowserFragment externalFragment;
	private WeakReference<WebBrowserFragment> runtimeFragment;
	private static final int EXTERNAL_ATTACH_MAX_ATTEMPTS = 50;
	private static final long EXTERNAL_ATTACH_RETRY_MS = 100L;

	public WebBrowserAddon() {
		this("web", "http://google.com");
	}

	protected WebBrowserAddon(String preferenceFile, String initialUrl) {
		App app = App.get();
		prefs = (app != null) ? app.getSharedPreferences(preferenceFile, Context.MODE_PRIVATE) : null;
		lastUrl = Pref.s("LAST_URL", initialUrl);
	}

	@IdRes
	@Override
	public int getAddonId() {
		return me.aap.fermata.R.id.web_browser_fragment;
	}

	@NonNull
	@Override
	public String getVoiceTarget() {
		return "web";
	}

	@NonNull
	@Override
	public ExternalPlaybackTargetKind getExternalPlaybackTargetKind() {
		return ExternalPlaybackTargetKind.EXTERNAL_HTTP;
	}

	@Override
	public int getExternalPlaybackPriority() {
		return 100;
	}

	@NonNull
	@Override
	public FutureSupplier<PlayableItem> createExternalPlaybackItem(DefaultMediaLib lib,
			ExternalPlaybackRequest request) {
		if (request.getTargetKind() != ExternalPlaybackTargetKind.EXTERNAL_HTTP)
			return ExternalPlaybackHandler.unavailable();
		return Completed.completed(new WebExternalPlaybackItem(lib, request,
				this::createExternalPlaybackEngine));
	}

	private MediaEngine createExternalPlaybackEngine(MediaEngine current,
			MediaEngine.Listener listener, ExternalPlaybackRequest request) {
		if ((current instanceof WebExternalMediaEngine engine) && engine.belongsTo(this))
			return current;
		return new WebExternalMediaEngine(this, request, listener);
	}

	@Override
	public void attachExternalPlayback(WebExternalMediaEngine engine) {
		externalEngine = engine;
		attachExternalPlayback(engine, 0);
	}

	boolean attachExternalFragment(WebBrowserFragment fragment) {
		WebExternalMediaEngine engine = externalEngine;
		if (engine == null) return false;
		externalFragment = fragment;
		return engine.attach(fragment);
	}

	void detachExternalFragment(WebBrowserFragment fragment) {
		if (externalFragment == fragment) externalFragment = null;
	}

	void attachRuntimeFragment(WebBrowserFragment fragment) {
		runtimeFragment = new WeakReference<>(fragment);
	}

	void detachRuntimeFragment(WebBrowserFragment fragment) {
		if ((runtimeFragment != null) && (runtimeFragment.get() == fragment)) runtimeFragment = null;
	}

	@Override
	public void detachExternalPlayback(WebExternalMediaEngine engine) {
		if (externalEngine != engine) return;
		externalEngine = null;
		WebBrowserFragment fragment = externalFragment;
		externalFragment = null;
		if (fragment != null) fragment.closeExternalPlayback(engine);
	}

	@Override
	public void stop() {
		WebExternalMediaEngine engine = externalEngine;
		if (engine != null) engine.close();
	}

	@Override
	public void onAutomotiveShutdown() {
		stop();
		WebBrowserFragment fragment = (runtimeFragment == null) ? null : runtimeFragment.get();
		if (fragment != null) fragment.onAutomotiveShutdown();
	}

	@Override
	public void onAutomotiveSessionStarted() {
		WebBrowserFragment fragment = (runtimeFragment == null) ? null : runtimeFragment.get();
		if (fragment != null) fragment.onAutomotiveSessionStarted();
	}

	private void attachExternalPlayback(WebExternalMediaEngine engine, int attempt) {
		if ((externalEngine != engine) || (attempt >= EXTERNAL_ATTACH_MAX_ATTEMPTS)) {
			if ((externalEngine == engine) && (attempt >= EXTERNAL_ATTACH_MAX_ATTEMPTS)) {
				Log.w("Timed out waiting for Web external playback surface");
				engine.close();
			}
			return;
		}
		MainActivityDelegate activity = currentActivity();
		if (activity == null) {
			FermataApplication.get().getHandler().postDelayed(
					() -> attachExternalPlayback(engine, attempt + 1), EXTERNAL_ATTACH_RETRY_MS);
			return;
		}
		activity.post(() -> {
			if (externalEngine != engine) return;
			ActivityFragment fragment = activity.showFragment(getAddonId());
			if ((fragment instanceof WebBrowserFragment web) && engine.attach(web)) return;
			activity.postDelayed(() -> attachExternalPlayback(engine, attempt + 1),
					EXTERNAL_ATTACH_RETRY_MS);
		});
	}

	private MainActivityDelegate currentActivity() {
		MainActivity mobile = MainActivity.getActiveInstance();
		if (mobile != null) {
			MainActivityDelegate activity = mobile.getActivityDelegate().peek();
			if (activity != null) return activity;
		}
		try {
			var resolver = ActivityDelegate.getContextToDelegate();
			if (resolver == null) return null;
			ActivityDelegate activity = resolver.apply(FermataApplication.get());
			return (activity instanceof MainActivityDelegate main) ? main : null;
		} catch (RuntimeException ignored) {
			return null;
		}
	}

	@NonNull
	@Override
	public AddonInfo getInfo() {
		return info;
	}

	@NonNull
	@Override
	public ActivityFragment createFragment() {
		return new WebBrowserFragment();
	}

	@Override
	public void contributeSettings(Context ctx, PreferenceStore store, PreferenceSet set,
																 ChangeableCondition visibility) {
		getPreferenceStore().addBroadcastListener(this::onPreferenceChanged);
		FermataApplication.get().getPreferenceStore().addBroadcastListener(this::onPreferenceChanged);
		MainActivityPrefs.get().addBroadcastListener(this::onPreferenceChanged);
		set.addListPref(o -> {
			o.store = getPreferenceStore();
			o.pref = getForceDarkPref();
			o.title = R.string.force_dark;
			o.subtitle = R.string.force_dark_sub;
			o.visibility = visibility;
			o.formatSubtitle = true;
			o.values = new int[]{R.string.force_dark_disabled, R.string.force_dark_enabled, R.string.force_dark_auto};
		});

		if (getClass() == WebBrowserAddon.class) {
			set.addBooleanPref(o -> {
				o.store = getPreferenceStore();
				o.pref = getDesktopVersionPref();
				o.title = R.string.desktop_version;
				o.visibility = visibility;
			});
			if (me.aap.fermata.BuildConfig.AUTO) {
				set.addBooleanPref(o -> {
					o.store = getPreferenceStore();
					o.pref = XF_AV_SYNC;
					o.title = R.string.xf_av_sync;
					o.subtitle = R.string.xf_av_sync_sub;
					o.visibility = visibility;
				});
			}
			set.addStringPref(o -> {
				o.store = getPreferenceStore();
				o.pref = getUserAgentPref();
				o.title = R.string.user_agent;
				o.stringHint = o.pref.getDefaultValue().get();
				o.visibility = visibility;
				o.maxLines = 3;
			});
			set.addStringPref(o -> {
				o.store = getPreferenceStore();
				o.pref = getUserAgentDesktopPref();
				o.title = R.string.user_agent_desktop;
				o.stringHint = o.pref.getDefaultValue().get();
				o.visibility = visibility;
				o.maxLines = 3;
			});
		}
	}

	public void onPreferenceChanged(PreferenceStore store, List<Pref<?>> prefs) {
		if (ignorePrefChange) return;
		ignorePrefChange = true;

		if (prefs.contains(getInfo().enabledPref)) {
			if (!store.getBooleanPref(getInfo().enabledPref)) {
				MainActivityPrefs ap = MainActivityPrefs.get();
				getPreferenceStore().applyBooleanPref(WEB_OPEN_ON_START, false);
				if (getInfo().className.equals(ap.getShowAddonOnStartPref()))
					ap.setShowAddonOnStartPref(null);
			}
		} else if (prefs.contains(WEB_OPEN_ON_START)) {
			MainActivityPrefs ap = MainActivityPrefs.get();
			if (store.getBooleanPref(WEB_OPEN_ON_START)) {
				ap.setShowAddonOnStartPref(getInfo().className);
			} else if (getInfo().className.equals(ap.getShowAddonOnStartPref())) {
				ap.setShowAddonOnStartPref(null);
			}
		} else if (prefs.contains(MainActivityPrefs.SHOW_ADDON_ON_START)) {
			getPreferenceStore().applyBooleanPref(WEB_OPEN_ON_START,
					getInfo().className.equals(MainActivityPrefs.get().getShowAddonOnStartPref()));
		}
		ignorePrefChange = false;
	}
	public SharedPreferenceStore getPreferenceStore() {
		return this;
	}

	private Collection<ListenerRef<Listener>> listeners;

	@NonNull
	@Override
	public SharedPreferences getSharedPreferences() {
		return prefs;
	}

	@Override
	public Collection<ListenerRef<Listener>> getBroadcastEventListeners() {
		return (listeners != null) ? listeners : (listeners = new LinkedList<>());
	}

	public Pref<IntSupplier> getForceDarkPref() {
		return DARK_MODE;
	}

	public Pref<Supplier<String>> getUserAgentPref() {
		return USER_AGENT;
	}

	public Pref<Supplier<String>> getUserAgentDesktopPref() {
		return USER_AGENT_DESKTOP;
	}

	public String getUserAgentDesktop() {
		Pref<Supplier<String>> p = getUserAgentDesktopPref();
		String ua = getPreferenceStore().getStringPref(p);
		return TextUtils.isNullOrBlank(ua) ? p.getDefaultValue().get() : ua;
	}

	public String getUserAgent() {
		Pref<Supplier<String>> p = getUserAgentPref();
		String ua = getPreferenceStore().getStringPref(p);
		return TextUtils.isNullOrBlank(ua) ? p.getDefaultValue().get() : ua;
	}

	public boolean isForceDark() {
		return getPreferenceStore().getIntPref(getForceDarkPref()) == 1;
	}

	public boolean isAutoDark() {
		return getPreferenceStore().getIntPref(getForceDarkPref()) == 2;
	}

	public Pref<BooleanSupplier> getDesktopVersionPref() {
		return DESKTOP_VERSION;
	}

	public Pref<Supplier<String[]>> getBookmarksPref() {
		return BOOKMARKS;
	}

	public boolean isDesktopVersion() {
		return getPreferenceStore().getBooleanPref(getDesktopVersionPref());
	}

	public void setDesktopVersion(boolean v) {
		getPreferenceStore().applyBooleanPref(DESKTOP_VERSION, v);
	}

	public boolean xfAvSyncEnabled() {
		return getPreferenceStore().getBooleanPref(XF_AV_SYNC);
	}

	Map<String, String> getBookmarks() {
		String[] p = getPreferenceStore().getStringArrayPref(getBookmarksPref());
		if (p.length == 0) return Collections.emptyMap();

		Map<String, String> m = new LinkedHashMap<>(p.length);
		for (int i = 0; i < p.length; i++) {
			m.put(p[i], p[++i]);
		}
		return m;
	}

	void addBookmark(String name, String url) {
		Map<String, String> m = getBookmarks();

		if (m.isEmpty()) {
			setBookmarks(Collections.singletonMap(url, name));
		} else {
			m.put(url, name);
			setBookmarks(m);
		}
	}

	void removeBookmark(String url) {
		Map<String, String> m = getBookmarks();

		if (!m.isEmpty()) {
			m.remove(url);
			setBookmarks(m);
		}
	}

	void setBookmarks(Map<String, String> m) {
		String[] p = new String[m.size() * 2];
		int i = 0;

		for (Map.Entry<String, String> e : m.entrySet()) {
			p[i++] = e.getKey();
			p[i++] = e.getValue();
		}

		getPreferenceStore().applyStringArrayPref(getBookmarksPref(), p);
	}

	protected String getLastUrl() {
		return getPreferenceStore().getStringPref(lastUrl);
	}

	protected void setLastUrl(String url) {
		if ((url != null) && url.startsWith("https://xf.invalid/")) return;
		getPreferenceStore().applyStringPref(lastUrl, url);
	}
}
