ALTER TABLE allocations
    DROP INDEX uq_active_ticket,
    ADD COLUMN table_slot TINYINT UNSIGNED NOT NULL DEFAULT 1,
    ADD COLUMN merge_group CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    ADD UNIQUE KEY uq_active_ticket_slot (active_ticket_id, table_slot),
    ADD UNIQUE KEY uq_merge_group_slot (merge_group, table_slot),
    ADD CHECK (table_slot = 1 OR (table_slot = 2 AND merge_group IS NOT NULL));
