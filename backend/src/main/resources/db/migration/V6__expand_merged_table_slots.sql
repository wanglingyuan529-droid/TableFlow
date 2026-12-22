ALTER TABLE allocations
    DROP CHECK allocations_chk_1,
    ADD CONSTRAINT ck_allocation_table_slot
        CHECK (table_slot = 1 OR (table_slot > 1 AND merge_group IS NOT NULL));
