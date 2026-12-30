CREATE TABLE t_check_suppression
(
    pk_check_suppression_id VARCHAR(36) NOT NULL PRIMARY KEY,
    check_name              TEXT,
    item_key                TEXT,
    until_condition         TEXT        NOT NULL,
    expires_at              TIMESTAMP   NOT NULL,
    comment                 TEXT,
    created_at              TIMESTAMP   NOT NULL
) charset = utf8mb4;
