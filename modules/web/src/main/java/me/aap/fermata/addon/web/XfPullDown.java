package me.aap.fermata.addon.web;

import android.view.MotionEvent;
import android.view.View;

import me.aap.utils.function.BooleanSupplier;

/**
 * Detects a downward swipe from the top edge of a car WebView to restore the hidden address bar or
 * exit fullscreen web video.
 */
final class XfPullDown {
	private static final float EDGE_DP = 40f;
	private static final float PULL_DP = 56f;
	private float downX;
	private float downY = -1f;
	private boolean done;

	boolean onTouch(View v, MotionEvent e, BooleanSupplier action) {
		float dp = v.getResources().getDisplayMetrics().density;

		switch (e.getActionMasked()) {
			case MotionEvent.ACTION_DOWN -> {
				done = false;
				downX = e.getX();
				downY = (e.getY() <= EDGE_DP * dp) ? e.getY() : -1f;
				return false;
			}
			case MotionEvent.ACTION_MOVE -> {
				if (done) return true;
				if (downY < 0f) return false;
				float dy = e.getY() - downY;
				if ((dy < PULL_DP * dp) || (dy < 2f * Math.abs(e.getX() - downX))) return false;
				downY = -1f;
				done = action.getAsBoolean();
				return done;
			}
			case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
				boolean d = done;
				done = false;
				downY = -1f;
				return d;
			}
			default -> {
				return done;
			}
		}
	}
}
