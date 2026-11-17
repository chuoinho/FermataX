package me.aap.fermata.addon.tv.xtream;

/**
 * @author Andrey Pavlenko
 */
public class XtreamStatus {
	private final boolean authenticated;
	private final String status;
	private final String message;
	private final long expiryTime;
	private final int activeConnections;
	private final int maxConnections;
	private final String timezone;

	public XtreamStatus(boolean authenticated, String status, String message) {
		this(authenticated, status, message, 0, -1, -1);
	}

	public XtreamStatus(boolean authenticated, String status, String message, long expiryTime,
										 int activeConnections, int maxConnections) {
		this(authenticated, status, message, expiryTime, activeConnections, maxConnections, null);
	}

	public XtreamStatus(boolean authenticated, String status, String message, long expiryTime,
			int activeConnections, int maxConnections, String timezone) {
		this.authenticated = authenticated;
		this.status = status;
		this.message = message;
		this.expiryTime = expiryTime;
		this.activeConnections = activeConnections;
		this.maxConnections = maxConnections;
		this.timezone = timezone;
	}

	public boolean isAuthenticated() {
		return authenticated;
	}

	public boolean isActive() {
		return authenticated && ((status == null) || "active".equalsIgnoreCase(status));
	}

	public boolean isExpired() {
		return "expired".equalsIgnoreCase(status) ||
				((expiryTime > 0) && (expiryTime * 1000L < System.currentTimeMillis()));
	}

	public String getStatus() {
		return status;
	}

	public String getMessage() {
		return message;
	}

	public long getExpiryTime() {
		return expiryTime;
	}

	public int getActiveConnections() {
		return activeConnections;
	}

	public int getMaxConnections() {
		return maxConnections;
	}

	/** server_info.timezone: the zone the panel's archive and timeshift times are in. */
	public String getTimezone() {
		return timezone;
	}
}
