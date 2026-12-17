-- Sign in with Heimdall: a login can belong to a Heimdall account (heimdall_sub = its id) instead of a password.
-- Such a login is named after the account's email, so usernames get longer; its password_hash is '!' (no bcrypt
-- hash looks like that, so no password ever matches it).
ALTER TABLE login_session ALTER COLUMN username TYPE varchar(254);
ALTER TABLE app_user ALTER COLUMN username TYPE varchar(254);
ALTER TABLE app_user ADD COLUMN heimdall_sub varchar(64) UNIQUE;
