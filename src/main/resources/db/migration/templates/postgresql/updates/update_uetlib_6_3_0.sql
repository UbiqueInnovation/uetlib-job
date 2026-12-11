CREATE TABLE t_check_suppression
(
    pk_check_suppression_id TEXT        NOT NULL PRIMARY KEY,
    check_name              TEXT,
    item_key                TEXT,
    until_condition         TEXT        NOT NULL,
    expires_at              TIMESTAMPTZ NOT NULL,
    comment                 TEXT,
    created_at              TIMESTAMPTZ NOT NULL
);
