package me.aap.fermata.addon.tv.xtream;

import org.junit.Assert;
import org.junit.Test;

public class XtreamAccountTest extends Assert {
	@Test
	public void catalogIdMatchingIsScopedToOneSource() {
		assertTrue(XtreamItemId.belongsToCatalog("tvxt:7:news:News:42", 7));
		assertTrue(XtreamItemId.belongsToCatalog("tvxe:7:series:Series:9:Name:1:3", 7));
		assertFalse(XtreamItemId.belongsToCatalog("tvxt:8:news:News:42", 7));
		assertFalse(XtreamItemId.belongsToCatalog("tvx:7", 7));
		assertFalse(XtreamItemId.belongsToCatalog("m3ut:7:test", 7));
	}


	@Test
	public void parsesM3uPortalUrlFromHostField() {
		XtreamAccount account = new XtreamAccount(0, null, 0,
				"http://portal.example.invalid:2082/get.php?username=test-user&password=test-pass&type=m3u&output=m3u8",
				0, null, null, 0, null, 0);

		assertEquals("http", account.getScheme());
		assertEquals("portal.example.invalid", account.getHost());
		assertEquals(2082, account.getPort());
		assertEquals("test-user", account.getUsername());
		assertEquals("test-pass", account.getPassword());
		assertEquals("m3u8", account.getOutput());
	}

	@Test
	public void parsesUserInfoPortalUrlFromHostField() {
		XtreamAccount account = new XtreamAccount(0, null, 0,
				"https://user%40mail.test:pass%23123@example.com:8443", 0, null, null, 0,
				null, 0);

		assertEquals("https", account.getScheme());
		assertEquals("example.com", account.getHost());
		assertEquals(8443, account.getPort());
		assertEquals("user@mail.test", account.getUsername());
		assertEquals("pass#123", account.getPassword());
	}

	@Test
	public void passwordAndPlaybackOptionsKeepTheCatalogRevision() {
		XtreamAccount original = account("portal.test", "user", "old-pass", 0, "Old", 20);
		XtreamAccount rotated = account("portal.test", "user", "new-pass", 1, "New", 45);

		assertTrue(XtreamSourceItem.sameCatalog(original, rotated));
		XtreamAccount resolved = XtreamSourceItem.requireAccountRevision(rotated, 0, 0);
		String liveUrl = resolved.buildLiveStreamUrl(42);
		assertTrue(liveUrl, liveUrl.contains("/live/user/new-pass/"));
		assertTrue(liveUrl, liveUrl.endsWith("/42.m3u8"));
	}

	@Test
	public void schemeOrPortChangeKeepsTheCatalog() {
		XtreamAccount http = new XtreamAccount(7, "P", 0, "portal.test", 8080, "user", "pass", 0,
				null, 20);
		XtreamAccount https = new XtreamAccount(7, "P", 1, "portal.test", 443, "user", "pass", 0,
				null, 20);

		assertTrue(XtreamSourceItem.sameCatalog(http, https));
	}

	@Test
	public void hostOrUsernameChangeCreatesANewCatalogRevision() {
		XtreamAccount original = account("portal.test", "user", "pass", 0, "Portal", 20);
		XtreamAccount newHost = account("other.test", "user", "pass", 0, "Portal", 20);
		XtreamAccount newUser = account("portal.test", "other", "pass", 0, "Portal", 20);

		assertFalse(XtreamSourceItem.sameCatalog(original, newHost));
		assertFalse(XtreamSourceItem.sameCatalog(original, newUser));
	}

	@Test(expected = IllegalStateException.class)
	public void staleCatalogItemCannotResolveAfterHostOrUsernameRevisionChanges() {
		XtreamAccount replacement = account("other.test", "user", "pass", 0, "Portal", 20);
		XtreamSourceItem.requireAccountRevision(replacement, 1, 0);
	}

	@Test
	public void timeshiftStartUsesPanelTimezone() {
		XtreamAccount account = account("panel.test", "user", "pass", 0, "Portal", 20);
		long start = java.time.Instant.parse("2026-01-15T10:00:00Z").toEpochMilli();

		String berlin = account.buildTimeshiftStreamUrl(5, start, 30 * 60000L, "Europe/Berlin");
		assertTrue(berlin, berlin.endsWith("/timeshift/user/pass/30/2026-01-15:11-00/5.ts"));
		String unknown = account.buildTimeshiftStreamUrl(5, start, 30 * 60000L, null);
		assertTrue(unknown, unknown.endsWith("/30/2026-01-15:10-00/5.ts"));
	}

	private static XtreamAccount account(String host, String user, String password, int output,
			String name, int timeout) {
		return new XtreamAccount(7, name, 0, host, 8080, user, password, output,
				"FermataX", timeout);
	}
}
