package me.aap.fermata.addon.tv.xtream;

import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.async.Completed.failed;

import java.io.IOException;

import me.aap.utils.async.FutureSupplier;

/**
 * Rejects a source only when the account is certainly unusable (bad login, expired, inactive).
 * Catalog and stream availability are not checked: a slow or dead first channel or a busy
 * connection slot must not prevent adding a valid account (#861).
 */
final class XtreamHealthChecker {
	private final XtreamAccount account;
	private final XtreamRepository repository;

	XtreamHealthChecker(XtreamAccount account, XtreamRepository repository) {
		this.account = account;
		this.repository = repository;
	}

	FutureSupplier<XtreamHealth> check() {
		XtreamHealth health = new XtreamHealth(account);
		return repository.validate().then(status -> {
			health.setStatus(status);
			IOException failure = health.accountFailure();
			return (failure != null) ? failed(failure) : completed(health);
		});
	}
}
