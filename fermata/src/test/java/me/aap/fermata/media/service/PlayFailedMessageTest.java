package me.aap.fermata.media.service;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import java.lang.reflect.Proxy;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import me.aap.fermata.media.lib.MediaLib.PlayableItem;

@RunWith(RobolectricTestRunner.class)
public class PlayFailedMessageTest {
	@Test
	public void namesTheItemNotItsInternalId() {
		Context ctx = RuntimeEnvironment.getApplication();
		PlayableItem item = (PlayableItem) Proxy.newProxyInstance(
				PlayableItem.class.getClassLoader(), new Class<?>[]{PlayableItem.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getName" -> "News 24";
					case "getId", "toString" -> "tvxt:1:1:Test%20live:1";
					default -> null;
				});

		assertEquals("Failed to play News 24",
				MediaSessionCallback.playFailedMessage(ctx, item, null));
		assertEquals("Failed to play News 24: timeout",
				MediaSessionCallback.playFailedMessage(ctx, item, "timeout"));
		assertEquals("Failed to play ", MediaSessionCallback.playFailedMessage(ctx, null, null));
	}
}
