-- 2026-11-12 사용자 지시(다음에 할 일 기능): 모든 화면 위 공지 띠.
-- 관리자가 공지 한 줄과 보여 줄 기간을 정하면 로그인 여부와 관계없이 화면 위에 띠로 보인다.
-- 기간 안이고 내리지 않은 공지 중 가장 늦게 시작한 하나만 보인다. 지우지 않고 closed_at으로 내린다(누가 언제 올리고 내렸는지 남김).
CREATE TABLE site_notices (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    body VARCHAR(200) NOT NULL,
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    created_by BIGINT NOT NULL REFERENCES users (id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_by BIGINT REFERENCES users (id),
    closed_at TIMESTAMPTZ,
    CONSTRAINT site_notices_body CHECK (length(btrim(body)) BETWEEN 1 AND 200),
    CONSTRAINT site_notices_period CHECK (ends_at > starts_at),
    CONSTRAINT site_notices_closed CHECK ((closed_at IS NULL) = (closed_by IS NULL))
);

CREATE INDEX site_notices_open ON site_notices (starts_at DESC) WHERE closed_at IS NULL;
