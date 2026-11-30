package me.aap.fermata.xf;

/**
 * Implemented by car-capable web fragments that can hide the top address bar for full-bleed
 * car browsing/video while restoring it via a top-edge pull-down gesture.
 */
public interface XfNavigable {
	default boolean xfFullScreen() {
		return false;
	}
}
