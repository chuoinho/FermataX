package me.aap.fermata.addon.tv.xtream;

import static me.aap.utils.text.TextUtils.isNullOrBlank;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * @author Andrey Pavlenko
 */
public class XtreamHealth {
	private final XtreamAccount account;
	private XtreamStatus status;

	public XtreamHealth(XtreamAccount account) {
		this.account = account;
	}

	public XtreamStatus getStatus() {
		return status;
	}

	public void setStatus(XtreamStatus status) {
		this.status = status;
	}

	public IOException accountFailure() {
		XtreamStatus s = status;
		if (s == null) return new IOException("Xtream health check failed.");

		if (s.isExpired()) {
			String expiry = formatExpiry(s.getExpiryTime());
			return new IOException(isNullOrBlank(expiry) ? "Xtream account is expired." :
					"Xtream account expired on " + expiry + ".");
		}

		if (!s.isAuthenticated()) {
			String msg = s.getMessage();
			if (isNullOrBlank(msg)) msg = s.getStatus();
			return new IOException(isNullOrBlank(msg) ?
					"Xtream authentication failed. Check username and password." :
					"Xtream authentication failed: " + msg);
		}

		if (!s.isActive()) {
			String msg = s.getMessage();
			if (isNullOrBlank(msg)) msg = s.getStatus();
			return new IOException(isNullOrBlank(msg) ? "Xtream account is not active." :
					"Xtream account is not active: " + msg);
		}

		return null;
	}

	private String formatExpiry(long expiryTime) {
		if (expiryTime <= 0) return null;
		return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(expiryTime * 1000L));
	}
}
