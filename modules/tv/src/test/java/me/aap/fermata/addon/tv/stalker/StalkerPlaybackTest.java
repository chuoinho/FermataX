package me.aap.fermata.addon.tv.stalker;

import static org.junit.Assert.assertTrue;

import java.net.URI;

import me.aap.fermata.media.net.PlaybackRequestProfile;

import org.junit.Test;

/** Stalker portals redirect create_link URLs and serve HLS segments from other hosts (#861). */
public class StalkerPlaybackTest {
	@Test
	public void allowsRedirectAndSegmentsOnOtherHosts() {
		URI link = URI.create("http://portal.example.invalid/play/live.php?stream=1&extension=m3u8");
		URI cdn = URI.create("http://cdn.example.invalid:8080/hls/1/index.m3u8");
		PlaybackRequestProfile profile = StalkerPlayback.profile(link, "stalker");

		assertTrue(profile.isRedirectAllowed(link, cdn));
		assertTrue(profile.isRedirectAllowed(cdn, URI.create("https://edge.example.invalid/1.ts")));
	}
}
