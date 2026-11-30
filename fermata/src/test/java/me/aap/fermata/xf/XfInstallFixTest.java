package me.aap.fermata.xf;

import static org.junit.Assert.assertEquals;

import android.os.Build;

import org.junit.Test;

import me.aap.fermata.xf.XfInstallFix.Verdict;

public class XfInstallFixTest {

	@Test
	public void acceptsPlayStoreInstalledViaSystemPackageInstaller() {
		assertEquals(Verdict.GOOD, XfInstallFix.verdict(
				XfInstallFix.PLAY_STORE, "com.google.android.packageinstaller", Build.VERSION_CODES.UPSIDE_DOWN_CAKE));
		assertEquals(Verdict.GOOD, XfInstallFix.verdict(
				XfInstallFix.PLAY_STORE, "com.android.packageinstaller", Build.VERSION_CODES.VANILLA_ICE_CREAM));
		assertEquals(Verdict.GOOD, XfInstallFix.verdict(
				XfInstallFix.PLAY_STORE, XfInstallFix.PLAY_STORE, Build.VERSION_CODES.VANILLA_ICE_CREAM));
	}

	@Test
	public void rejectsShellInitiatedOrSideloadedInstalls() {
		assertEquals(Verdict.BAD, XfInstallFix.verdict(
				XfInstallFix.PLAY_STORE, XfInstallFix.SHELL, Build.VERSION_CODES.UPSIDE_DOWN_CAKE));
		assertEquals(Verdict.BAD, XfInstallFix.verdict(
				"com.google.android.packageinstaller", "com.google.android.packageinstaller", Build.VERSION_CODES.UPSIDE_DOWN_CAKE));
		assertEquals(Verdict.BAD, XfInstallFix.verdict(
				null, null, Build.VERSION_CODES.UPSIDE_DOWN_CAKE));
	}

	@Test
	public void handlesPreRAndUnreadableSources() {
		assertEquals(Verdict.GOOD, XfInstallFix.verdict(
				XfInstallFix.PLAY_STORE, null, Build.VERSION_CODES.Q));
		assertEquals(Verdict.UNKNOWN, XfInstallFix.verdict(
				"?", null, Build.VERSION_CODES.UPSIDE_DOWN_CAKE));
	}
}
