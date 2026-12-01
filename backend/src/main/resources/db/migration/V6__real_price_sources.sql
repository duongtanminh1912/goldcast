-- Stooq va feed XML cua SJC chan client tu dong (thach thuc JavaScript, Cloudflare 403)
-- tu thang 10/2026: production chua tung nhan duoc mot diem gia that nao tu hai nguon do.
-- Chuyen cac chuoi sang nguon tra du lieu theo ngay va goi duoc tu may chu.
--
-- Tuong thich rollback: ban ung dung truoc khong co provider nao mang ten moi, nen chi
-- dung ingest cho cac chuoi nay; du lieu va schema giu nguyen.
UPDATE instrument SET source = 'currency-api', updated_at = now()
 WHERE code = 'XAUUSD' AND source = 'stooq';

UPDATE instrument SET source = 'vietcombank', updated_at = now()
 WHERE code = 'USDVND' AND source = 'stooq';

UPDATE instrument SET source = 'pnj', updated_at = now()
 WHERE code IN ('SJC_HCM', 'SJC_HN', 'SJC_RING') AND source = 'sjc';

-- PNJ khong niem yet vang nhan SJC; chuoi nay chuyen sang vang PNJ 999.9 (nhan tron).
-- Giu ma SJC_RING de khong vo URL va bookmark.
UPDATE instrument SET name = 'Vàng nhẫn PNJ 999,9', updated_at = now()
 WHERE code = 'SJC_RING' AND source = 'pnj';
