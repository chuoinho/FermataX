package me.aap.fermata.addon.web;

import android.webkit.JavascriptInterface;

import androidx.annotation.Keep;

import me.aap.utils.app.App;
import me.aap.utils.log.Log;

/**
 * @author Andrey Pavlenko
 */
public class FermataJsInterface {
	public static final String NAME = "Fermata";
	public static final String JS_EVENT = "window.Fermata.event";
	private static final int MAX_EVENT_DATA = 64 * 1024;
	public static final int JS_EDIT = 0;
	public static final int JS_ERR = 1;
	protected static final int JS_LAST = 1;
	public static final int JS_XF_MIC = JS_LAST + 50;
	public static final int JS_XF_LOG = JS_LAST + 51;
	public static final int JS_XF_STATE = JS_LAST + 52;
	public static final int JS_XF_BADGE = JS_LAST + 53;
	private final FermataWebView webView;

	public FermataJsInterface(FermataWebView webView) {
		this.webView = webView;
	}

	public FermataWebView getWebView() {
		return webView;
	}

	@Keep
	@SuppressWarnings("unused")
	@JavascriptInterface
	public void event(int event, String data) {
		if ((data != null) && (data.length() > MAX_EVENT_DATA)) return;
		App.get().run(() -> handleEvent(event, data));
	}

	@Keep
	@SuppressWarnings("unused")
	@JavascriptInterface
	public int xfShiftMs() {
		return XfWebSync.shiftMs(getWebView());
	}

	protected void handleEvent(int event, String data) {
		switch (event) {
			case JS_EDIT:
				Log.d("Edit text event: ", data);
				getWebView().showKeyboard(data);
				break;
			case JS_ERR:
				Log.e("JavaScript error: ", data);
				break;
			case JS_XF_MIC:
				XfWebSync.mic(getWebView(), data);
				break;
			case JS_XF_LOG:
				XfWebSync.log(getWebView(), data);
				break;
			case JS_XF_STATE:
				XfWebSync.saveState(getWebView(), data);
				break;
			case JS_XF_BADGE:
				XfWebSync.saveBadgePos(getWebView(), data);
				break;
		}
	}
}
