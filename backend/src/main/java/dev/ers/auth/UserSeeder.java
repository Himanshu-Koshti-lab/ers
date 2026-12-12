package dev.ers.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import dev.ers.config.ErsProperties;

/**
 * Creates the configured admin (ERS_ADMIN_PASSWORD) and user (ERS_USER_PASSWORD) when those usernames do not
 * exist yet. A login that exists is never changed here: passwords are changed in the UI. ERS will not start without
 * any login at all.
 */
@Component
public class UserSeeder implements SmartInitializingSingleton {

	private static final Logger log = LoggerFactory.getLogger(UserSeeder.class);

	private final UserStore users;
	private final ErsProperties props;

	public UserSeeder(UserStore users, ErsProperties props) {
		this.users = users;
		this.props = props;
	}

	@Override
	public void afterSingletonsInstantiated() {
		var a = props.auth();
		seed(a.adminUsername(), a.adminPassword(), Role.admin);
		seed(a.userUsername(), a.userPassword(), Role.user);
		if (users.count() == 0) {
			throw new IllegalStateException(
					"No ERS logins yet: set ERS_ADMIN_PASSWORD (at least 12 characters; optionally ERS_ADMIN_USERNAME) to create the first admin");
		}
		if (a.devLogin()) {
			log.warn("ERS_DEV_LOGIN is on: the login page shows the seeded logins with their passwords. Development only!");
		}
	}

	private void seed(String username, String password, Role role) {
		if (password == null || password.isBlank() || users.exists(username)) {
			return;
		}
		users.create(username, password, role);
		log.info("Created the {} login '{}'", role, username);
	}
}
