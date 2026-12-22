CREATE TABLE ticket_calls (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    ticket_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    CONSTRAINT fk_call_ticket FOREIGN KEY (ticket_id) REFERENCES tickets (id) ON DELETE CASCADE,
    INDEX ix_call_ticket (ticket_id, id)
) ENGINE = InnoDB;
