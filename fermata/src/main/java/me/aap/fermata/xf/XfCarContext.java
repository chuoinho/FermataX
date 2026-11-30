package me.aap.fermata.xf;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.view.LayoutInflater;

import androidx.annotation.Nullable;

import me.aap.utils.log.Log;

/**
 * Ensures views inflated on the Android Auto car screen always receive the car activity's
 * {@link Resources} and {@link Configuration} rather than the phone's portrait/DPI configuration
 * transiently reported by newer Android Auto hosts during initial attach or reconnect.
 */
public final class XfCarContext extends ContextWrapper {
	private final Resources res;
	@Nullable
	private Resources.Theme theme;
	@Nullable
	private LayoutInflater inflater;

	private XfCarContext(Context host, Resources car) {
		super(host);
		res = car;
	}

	public static LayoutInflater inflater(LayoutInflater host, Context carActivity) {
		try {
			Context hc = host.getContext();
			if (hc instanceof XfCarContext) return host;
			Resources car = carActivity.getResources();
			Resources hr = hc.getResources();
			if (hr == car) return host;
			XfCarContext ctx = new XfCarContext(hc, car);
			ctx.getTheme();
			LayoutInflater li = host.cloneInContext(ctx);
			ctx.inflater = li;
			Configuration h = hr.getConfiguration();
			Configuration c = car.getConfiguration();
			Log.i("Car layout context wrapped: host=", h.densityDpi, "dpi w", h.screenWidthDp,
					" -> car=", c.densityDpi, "dpi w", c.screenWidthDp);
			return li;
		} catch (Throwable ex) {
			Log.w("Car layout wrapper fallback: ", ex);
			return host;
		}
	}

	@Override
	public Resources getResources() {
		return res;
	}

	@Override
	public AssetManager getAssets() {
		return res.getAssets();
	}

	@Override
	public Resources.Theme getTheme() {
		Resources.Theme t = theme;
		if (t == null) {
			t = res.newTheme();
			Resources.Theme ht = getBaseContext().getTheme();
			if (ht != null) t.setTo(ht);
			theme = t;
		}
		return t;
	}

	@Override
	public Object getSystemService(String name) {
		if (LAYOUT_INFLATER_SERVICE.equals(name)) {
			LayoutInflater li = inflater;
			if (li != null) return li;
		}
		return super.getSystemService(name);
	}
}
