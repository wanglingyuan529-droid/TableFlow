CREATE TABLE restaurant_write_lock (
    id TINYINT UNSIGNED PRIMARY KEY,
    CHECK (id = 1)
) ENGINE = InnoDB;

INSERT INTO restaurant_write_lock (id) VALUES (1);

CREATE TABLE dining_tables (
    code VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    category CHAR(1) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    capacity TINYINT UNSIGNED NOT NULL,
    area VARCHAR(32) NOT NULL,
    x SMALLINT UNSIGNED NOT NULL,
    y SMALLINT UNSIGNED NOT NULL,
    window_side BOOLEAN NOT NULL,
    quiet BOOLEAN NOT NULL,
    near_entrance BOOLEAN NOT NULL,
    child_chair BOOLEAN NOT NULL,
    stroller_space BOOLEAN NOT NULL,
    status VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'AVAILABLE',
    CHECK (category IN ('A', 'B', 'C', 'D')),
    CHECK (capacity BETWEEN 1 AND 10),
    CHECK (status IN ('AVAILABLE', 'RESERVED', 'OCCUPIED', 'CLEANING', 'DISABLED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE ticket_sequences (
    business_date DATE NOT NULL,
    category CHAR(1) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    ticket_number INT UNSIGNED NOT NULL,
    PRIMARY KEY (business_date, category),
    CHECK (category IN ('A', 'B', 'C', 'D')),
    CHECK (ticket_number > 0)
) ENGINE = InnoDB;

CREATE TABLE tickets (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    business_date DATE NOT NULL,
    category CHAR(1) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    ticket_number INT UNSIGNED NOT NULL,
    party_size TINYINT UNSIGNED NOT NULL,
    required_features VARCHAR(256) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    preferred_features VARCHAR(256) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    note VARCHAR(500) NOT NULL,
    access_token VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    called_at DATETIME(6),
    hold_until DATETIME(6),
    seated_at DATETIME(6),
    departed_at DATETIME(6),
    table_code VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin,
    replaced_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    CONSTRAINT fk_ticket_table FOREIGN KEY (table_code) REFERENCES dining_tables (code),
    CONSTRAINT fk_ticket_replacement FOREIGN KEY (replaced_by) REFERENCES tickets (id),
    CONSTRAINT uq_ticket_number UNIQUE (business_date, category, ticket_number),
    INDEX ix_ticket_queue (category, status, created_at, business_date, ticket_number),
    INDEX ix_ticket_expiry (status, hold_until),
    CHECK (category IN ('A', 'B', 'C', 'D')),
    CHECK (ticket_number > 0),
    CHECK (party_size BETWEEN 1 AND 10),
    CHECK (status IN ('WAITING', 'CALLED', 'DINING', 'COMPLETED', 'CANCELLED', 'NO_SHOW'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE allocations (
    id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
    ticket_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    table_code VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    assigned_at DATETIME(6) NOT NULL,
    seated_at DATETIME(6),
    ended_at DATETIME(6),
    cleaned_at DATETIME(6),
    active_ticket_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin
        GENERATED ALWAYS AS (CASE WHEN ended_at IS NULL THEN ticket_id END) STORED,
    active_table_code VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin
        GENERATED ALWAYS AS (CASE WHEN ended_at IS NULL THEN table_code END) STORED,
    CONSTRAINT fk_allocation_ticket FOREIGN KEY (ticket_id) REFERENCES tickets (id),
    CONSTRAINT fk_allocation_table FOREIGN KEY (table_code) REFERENCES dining_tables (code),
    CONSTRAINT uq_active_ticket UNIQUE (active_ticket_id),
    CONSTRAINT uq_active_table UNIQUE (active_table_code),
    INDEX ix_table_cleanup (table_code, cleaned_at, ended_at)
) ENGINE = InnoDB;

CREATE TABLE command_results (
    request_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    fingerprint VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    ticket_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    CONSTRAINT fk_command_ticket FOREIGN KEY (ticket_id) REFERENCES tickets (id)
) ENGINE = InnoDB;
