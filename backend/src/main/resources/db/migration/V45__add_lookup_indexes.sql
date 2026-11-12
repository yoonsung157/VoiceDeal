-- 2026-11-12 백엔드 점검(백엔드점검보고서.md 2-6, 2-11).

-- "미정산 베팅이 있는지"(GameSessionRepository.hasUnsettledBet)는 회원의 자리마다 ACCEPTED 베팅을 찾는다.
-- 인덱스가 없어 미정산이 없는 보통의 경우 그 회원의 베팅을 끝까지 읽었다. 미정산 베팅은 언제나 몇 줄뿐이라 이 인덱스는 아주 작다.
CREATE INDEX bets_accepted ON bets (session_player_id) WHERE status = 'ACCEPTED';

-- 친구 찾기(FriendService.search)의 닉네임 앞부분 검색: lower(nickname) LIKE 'abc%'.
CREATE INDEX users_nickname_prefix ON users (lower(nickname) text_pattern_ops);
