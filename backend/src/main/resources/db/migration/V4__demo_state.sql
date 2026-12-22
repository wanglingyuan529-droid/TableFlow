CREATE TABLE demo_state (
    id TINYINT UNSIGNED PRIMARY KEY,
    scenario VARCHAR(20) NOT NULL,
    virtual_anchor DATETIME(6) NOT NULL,
    wall_anchor DATETIME(6) NOT NULL,
    speed SMALLINT UNSIGNED NOT NULL,
    running BOOLEAN NOT NULL,
    next_arrival DATETIME(6) NOT NULL,
    CHECK (id = 1),
    CHECK (speed IN (1, 10, 60, 120))
) ENGINE = InnoDB;

CREATE TABLE demo_requests (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    operation VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
) ENGINE = InnoDB;
