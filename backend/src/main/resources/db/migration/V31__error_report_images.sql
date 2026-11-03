-- 오류 신고 사진 첨부(2026-11-03 사용자 지시 "오류신고할때 사진첨부도 가능하게").
-- 신고 하나에 사진 최대 3장, 장마다 1.5MB까지(브라우저가 줄여서 보낸다). JPEG·PNG·WebP만 받는다.
-- 원래 파일 이름은 저장하지 않는다(개인 정보가 섞일 수 있어서).
CREATE TABLE error_report_images (
    report_id  BIGINT      NOT NULL REFERENCES error_reports (id),
    position   SMALLINT    NOT NULL CHECK (position BETWEEN 1 AND 3),
    mime_type  VARCHAR(20) NOT NULL CHECK (mime_type IN ('image/jpeg', 'image/png', 'image/webp')),
    data       BYTEA       NOT NULL CHECK (octet_length(data) BETWEEN 1 AND 1572864),
    PRIMARY KEY (report_id, position)
);
