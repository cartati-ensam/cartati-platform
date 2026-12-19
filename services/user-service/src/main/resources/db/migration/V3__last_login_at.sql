-- =============================================================================
-- user-service · users_db · V3: date of the last successful login (CFL-154)
--
-- Why: the admin screens show when a user last logged in (UserResponse.lastLoginAt).
-- NULL = never logged in since this column exists.
--
-- Never edit this file once merged: every later change goes in V4__, V5__ ...
-- =============================================================================

ALTER TABLE users ADD COLUMN last_login_at TIMESTAMPTZ;
