-- =============================================================================
-- user-service · users_db · V2: initial schema (CFL-38)
-- Source: docs/database/CARTATI_database_v2.pdf (v2.1), page P7.
-- Until now Hibernate created the table (ddl-auto: update); from now on the schema
-- belongs to Flyway and Hibernate only validates it (ddl-auto: validate).
--
-- Rules applied to every table:
--   - ids are UUID; other services keep users.id as a plain column (no FK across databases)
--   - created_at TIMESTAMPTZ in UTC
--   - passwords only as a BCrypt hash, tokens only as a hash
--
-- Never edit this file once merged: every later change goes in V3__, V4__ ...
-- =============================================================================

-- A person who logs in: bank staff, cardholder, merchant or teacher.
-- Same columns as the User entity (com.bankati.user.domain.User).
CREATE TABLE users (
    id                    UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    phone_number          VARCHAR(10)  NOT NULL CHECK (phone_number ~ '^[0-9]{10}$'),  -- the login
    first_name            VARCHAR(100) NOT NULL,
    last_name             VARCHAR(100) NOT NULL,
    national_id           VARCHAR(20)  NOT NULL,                                       -- CIN
    email                 VARCHAR(150),                                                -- optional
    password_hash         VARCHAR(100) NOT NULL,                                       -- BCrypt, never the password
    role                  VARCHAR(20)  NOT NULL
                                       CHECK (role IN ('ADMIN', 'AGENT', 'CLIENT', 'MERCHANT', 'ENSEIGNANT')),
    status                VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'BLOCKED')),
    must_change_password  BOOLEAN      NOT NULL DEFAULT TRUE,                          -- temporary password
    failed_attempts       INTEGER      NOT NULL DEFAULT 0 CHECK (failed_attempts >= 0),
    locked_at             TIMESTAMPTZ,                                                 -- set when blocked after 5 failures
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by            UUID         REFERENCES users (id),                          -- NULL for the initial admin
    version               BIGINT       NOT NULL DEFAULT 0,                             -- optimistic lock (@Version)
    CONSTRAINT uq_users_phone_number UNIQUE (phone_number),
    CONSTRAINT uq_users_national_id UNIQUE (national_id)
);
-- Email is optional but unique when present, whatever its case.
CREATE UNIQUE INDEX uq_users_email ON users (lower(email)) WHERE email IS NOT NULL;
CREATE INDEX idx_users_role ON users (role);

-- Every login try, successful or not: audit and the "5 failed logins" rule.
-- A try with an unknown phone number has no user and is not stored here.
CREATE TABLE login_attempts (
    id            UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id       UUID        NOT NULL REFERENCES users (id),
    success       BOOLEAN     NOT NULL,
    attempted_at  TIMESTAMPTZ NOT NULL DEFAULT now()    -- the creation time of the row
);
CREATE INDEX idx_login_attempts_user ON login_attempts (user_id, attempted_at DESC);

-- Refresh tokens of the JWT sessions. Only the SHA-256 of the token is stored:
-- a stolen database does not give working tokens.
CREATE TABLE refresh_tokens (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID        NOT NULL REFERENCES users (id),
    token_hash  CHAR(64)    NOT NULL CHECK (token_hash ~ '^[0-9a-f]{64}$'),   -- SHA-256 hex
    expires_at  TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash),
    CHECK (expires_at > created_at)
);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id);
