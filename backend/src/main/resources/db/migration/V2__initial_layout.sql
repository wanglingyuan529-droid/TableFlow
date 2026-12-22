INSERT INTO dining_tables (
    code, category, capacity, area, x, y, window_side, quiet, near_entrance, child_chair, stroller_space
) VALUES
    ('A01', 'A',  2, '靠窗区',   90,  85, TRUE,  TRUE,  FALSE, FALSE, FALSE),
    ('A02', 'A',  2, '靠窗区',  205,  85, TRUE,  TRUE,  FALSE, TRUE,  FALSE),
    ('A03', 'A',  2, '靠窗区',  320,  85, TRUE,  TRUE,  FALSE, TRUE,  FALSE),
    ('A04', 'A',  2, '靠窗区',  435,  85, TRUE,  TRUE,  FALSE, FALSE, FALSE),
    ('A05', 'A',  2, '入口区',  116, 460, FALSE, FALSE, TRUE,  TRUE,  FALSE),
    ('A06', 'A',  2, '入口区',  216, 460, FALSE, FALSE, TRUE,  TRUE,  TRUE),
    ('A07', 'A',  2, '入口区',  316, 460, FALSE, FALSE, TRUE,  TRUE,  TRUE),
    ('B01', 'B',  4, '靠窗区',  550,  85, TRUE,  TRUE,  FALSE, TRUE,  FALSE),
    ('B02', 'B',  4, '大厅',     90, 210, FALSE, FALSE, FALSE, TRUE,  FALSE),
    ('B03', 'B',  4, '大厅',    205, 210, FALSE, FALSE, FALSE, TRUE,  TRUE),
    ('B04', 'B',  4, '大厅',    320, 210, FALSE, FALSE, FALSE, TRUE,  TRUE),
    ('B05', 'B',  4, '大厅',    435, 210, FALSE, FALSE, FALSE, TRUE,  FALSE),
    ('B06', 'B',  4, '大厅',     90, 340, FALSE, FALSE, FALSE, TRUE,  FALSE),
    ('B07', 'B',  4, '大厅',    205, 340, FALSE, FALSE, FALSE, TRUE,  TRUE),
    ('B08', 'B',  4, '大厅',    320, 340, FALSE, FALSE, FALSE, TRUE,  FALSE),
    ('C01', 'C',  6, '家庭区',  608, 225, FALSE, FALSE, FALSE, TRUE,  FALSE),
    ('C02', 'C',  6, '靠窗区',  700,  85, TRUE,  TRUE,  FALSE, TRUE,  TRUE),
    ('C03', 'C',  6, '家庭区',  608, 365, FALSE, FALSE, FALSE, TRUE,  TRUE),
    ('C04', 'C',  6, '家庭区',  763, 365, FALSE, FALSE, FALSE, TRUE,  TRUE),
    ('V01', 'D', 10, '包间',    805, 220, FALSE, TRUE,  FALSE, TRUE,  TRUE);
