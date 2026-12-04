-- Refresh token family tracking for single-use rotation & reuse detection
ALTER TABLE refresh_tokens
    ADD COLUMN family_id       VARCHAR(26),
    ADD COLUMN parent_token_id VARCHAR(26),
    ADD COLUMN replaced_by_id  VARCHAR(26),
    ADD COLUMN used_at         TIMESTAMPTZ;

-- Backfill any pre-existing rows so each legacy token forms its own family root
UPDATE refresh_tokens SET family_id = id WHERE family_id IS NULL;

ALTER TABLE refresh_tokens
    ALTER COLUMN family_id SET NOT NULL;

CREATE UNIQUE INDEX uq_rt_token_hash ON refresh_tokens (token_hash);
CREATE INDEX idx_rt_family_id ON refresh_tokens (family_id);
