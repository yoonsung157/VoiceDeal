import { useEffect, useState } from 'react';
import { dashboard, history, member, members, sentMessages, STATUS_LABELS } from '../features/admin/api';
import { backupNotice } from '../features/admin/backup';
import { serverNotice } from '../features/admin/server';
import { databaseNotice } from '../features/admin/database';
import type { Dashboard, Member, Page, Row } from '../features/admin/api';
import { BalanceEditor } from '../features/admin/BalanceEditor';
import { MessageComposer } from '../features/admin/MessageComposer';
import { adminInquiries } from '../features/inquiry/api';
import type { InquiryStatus } from '../features/inquiry/api';
import { AnswerEditor, IgnoreButton } from '../features/inquiry/AnswerEditor';
import { adminReports, parseClientErrors, reportImageUrl } from '../features/report/api';
import type { ReportStatus } from '../features/report/api';
import { ResolveButton } from '../features/report/ReportDialog';
import { betOutcome, betPlace, outcomeTone } from '../features/admin/betPlace';
import { StatusEditor } from '../features/admin/StatusEditor';
import { TopUpBonusEditor } from '../features/admin/TopUpBonusEditor';
import { NoticeAdmin } from '../features/notice/NoticeAdmin';

type Tab = 'dashboard' | 'users' | 'games' | 'transactions' | 'messages' | 'inquiries' | 'errors' | 'notices';
const tabs: Record<Tab,string> = { dashboard: '대시보드', users: '회원 관리', games: '게임 기록', transactions: '칩 거래', messages: '메시지 보내기', inquiries: '문의함', errors: '오류 신고', notices: '공지' };
const reportStatuses: Record<ReportStatus,string> = { OPEN: '처리 전', RESOLVED: '처리 완료', ALL: '전체' };
const statuses: Record<InquiryStatus,string> = { OPEN: '답변 대기', ANSWERED: '답변 완료', IGNORED: '닫음(무시)', ALL: '전체' };
const games: Record<string,string> = { BACCARAT:'바카라', BLACKJACK:'블랙잭', SEVEN_POKER:'세븐 포커', SLOT:'슬롯', ROULETTE:'룰렛', SIC_BO:'다이사이', VIDEO_POKER:'비디오 포커', DRAGON_TIGER:'드래곤 타이거', RACCOON_HUNT:'너구리 찾기', ULTIMATE_HOLDEM:'얼티밋 홀덤', HOLDEM:'텍사스 홀덤', HILO:'하이로우', CRASH:'너구리 크래시', RACCOON_RACE:'너구리 경주', BACCARAT_SQUEEZE:'바카라(스퀴즈)', DRAGON_TIGER_SQUEEZE:'드래곤타이거(스퀴즈)' };
const types: Record<string,string> = { INITIAL_GRANT:'초기 지급', TOP_UP:'무료 충전', BET_DEBIT:'베팅 차감', POT_DEBIT:'포커 베팅', POT_RETURN:'포커 반환', SETTLEMENT:'정산', REFUND:'환불', ADMIN_ADJUSTMENT:'관리자 수정', MESSAGE_GIFT:'메시지 칩', SHOP_PURCHASE:'상점 구매' };
const display = (value: unknown) => typeof value === 'number' ? value.toLocaleString('ko-KR') : value == null ? '—' : String(value);
const time = (value: unknown) => {
  const date = new Date(String(value));
  return Number.isNaN(date.valueOf()) ? '—' : date.toLocaleString('ko-KR', { timeZone:'Asia/Seoul' });
};
const errorText = (error: unknown) => error instanceof Error ? error.message : '조회에 실패했어요.';

/** 필터/페이지가 바뀌면 이전 조회를 취소하여 늦게 도착한 응답이 표를 덮어쓰지 않게 한다. */
export function AdminPage() {
  const [tab,setTab] = useState<Tab>('dashboard');
  const [overview,setOverview] = useState<Dashboard>();
  const [list,setList] = useState<Page<Row>>();
  const [users,setUsers] = useState<Page<Member>>();
  const [selected,setSelected] = useState<Member>();
  const [page,setPage] = useState(0);
  const [version,setVersion] = useState(0);
  const [loading,setLoading] = useState(false);
  const [message,setMessage] = useState('');
  const [search,setSearch] = useState('');
  const [filter,setFilter] = useState({ userId:'', game:'', from:'', to:'' });
  const [query,setQuery] = useState('');
  const [selecting,setSelecting] = useState(false);
  const [messageTarget,setMessageTarget] = useState<number>();
  useEffect(() => {
    // 공지 탭은 NoticeAdmin이 스스로 불러온다.
    if (tab === 'notices') { setLoading(false); setMessage(''); return; }
    const controller = new AbortController(); let active = true;
    setLoading(true); setMessage(''); setList(undefined); setUsers(undefined);
    const params = new URLSearchParams(query); params.set('page',String(page));
    const load = async () => {
      try {
        if (tab === 'dashboard') { const result = await dashboard(controller.signal); if (active) setOverview(result); }
        else if (tab === 'users') { const result = await members(params.toString(),controller.signal); if (active) setUsers(result); }
        else if (tab === 'messages') { const result = await sentMessages(params.toString(),controller.signal); if (active) setList(result); }
        else if (tab === 'inquiries') { const result = await adminInquiries(params.toString(),controller.signal); if (active) setList(result); }
        else if (tab === 'errors') { const result = await adminReports(params.toString(),controller.signal); if (active) setList(result); }
        else { const result = await history(tab,params.toString(),controller.signal); if (active) setList(result); }
      } catch (error) { if (active) setMessage(errorText(error)); }
      finally { if (active) setLoading(false); }
    };
    void load(); return () => { active=false; controller.abort(); };
  },[tab,page,query,version]);
  const switchTab = (next: Tab) => { setTab(next); setPage(0); setQuery(''); setMessage(''); setSelected(undefined); setSearch(''); setFilter({userId:'',game:'',from:'',to:''}); setMessageTarget(undefined); };
  const showHistory = (next: 'games'|'transactions', user: Member) => {
    switchTab(next); setFilter({userId:String(user.id),game:'',from:'',to:''}); setQuery(new URLSearchParams({userId:String(user.id)}).toString());
  };
  const selectMember = async (id: number) => {
    if (selecting) return;
    setSelecting(true); setSelected(undefined); setMessage('');
    try { setSelected(await member(id)); } catch(error) { setMessage(errorText(error)); }
    finally { setSelecting(false); }
  };
  const pagination = (result: Page<unknown>) => <div className="admin-pagination">
    <button type="button" className="cancel" disabled={loading || page===0} onClick={() => setPage(page-1)}>이전</button>
    <span>{page+1}페이지 · 총 {display(result.total)}건 · 페이지당 {result.pageSize}건</span>
    <button type="button" className="cancel" disabled={loading || (page+1)*result.pageSize>=result.total} onClick={() => setPage(page+1)}>다음</button>
  </div>;
  return <div className="admin-page">
    <a className="back-link" href="#/">← 로비</a>
    <div className="admin-heading"><div><p className="eyebrow">ADMIN CONSOLE</p><h1>운영 관리</h1></div>
      <button className="cancel" type="button" disabled={loading} onClick={() => { setSelected(undefined); setVersion(version+1); }}>새로고침</button></div>
    <nav className="admin-tabs" aria-label="관리자 메뉴">{(Object.keys(tabs) as Tab[]).map((key) => <button type="button" key={key} className={tab===key ? 'primary':'cancel'} aria-current={tab===key ? 'page':undefined} onClick={() => switchTab(key)}>{tabs[key]}</button>)}</nav>
    {message && <p role="alert" className="message">{message}</p>}
    {loading && <p role="status">조회 중…</p>}
    {tab==='dashboard' && overview && !loading && !message && <>
      <p className="admin-note">오늘: {overview.date} · 한국 시간 · 가상 칩 통계</p>
      {(() => { const notice = backupNotice(overview.offsiteBackup); const backup = overview.offsiteBackup;
        return <section className={`admin-backup admin-backup-${notice.tone}`} role={notice.tone === 'warn' ? 'alert' : undefined}>
          <h2>{notice.title}</h2><p>{notice.detail}</p>
          {backup && backup.state !== 'NONE' && <p className="admin-note">마지막 성공 {time(backup.lastSuccessAt)} · 마지막 시도 {time(backup.lastAttemptAt)}{backup.file ? ` · ${backup.file}` : ''}</p>}
        </section>; })()}
      {(() => { const notice = serverNotice(overview.server);
        return <section className={`admin-backup admin-backup-${notice.tone}`} role={notice.tone === 'warn' ? 'alert' : undefined}>
          <h2>{notice.title}</h2>
          {notice.rows.length ? <dl className="admin-server">{notice.rows.map((row) => <div key={row.label} className={row.warn ? 'admin-server-warn' : undefined}>
            <dt>{row.label}</dt><dd>{row.value}{row.warn && ' · 기준 넘음'}</dd></div>)}</dl>
            : <p>이 서버는 상태 정보를 보내지 않았어요.</p>}
        </section>; })()}
      {(() => { const notice = databaseNotice(overview.database, time);
        const rows = (list: typeof notice.tables) => <dl className="admin-server">{list.map((row) => <div key={row.label} className={row.warn ? 'admin-server-warn' : undefined}>
          <dt>{row.label}</dt><dd>{row.value}</dd></div>)}</dl>;
        return <section className={`admin-backup admin-backup-${notice.tone}`} role={notice.tone === 'warn' ? 'alert' : undefined}>
          <h2>{notice.title}</h2>
          {overview.database ? <>
            <p className="admin-note">큰 표 (인덱스 포함 크기 · 줄 수는 통계 대략값)</p>{rows(notice.tables)}
            <p className="admin-note">기록 정리 (한 시간마다 · 마지막으로 지운 개수 · 한국 시간)</p>
            {notice.cleanup.length ? rows(notice.cleanup) : <p>앱을 켠 뒤 아직 정리가 돌지 않았어요(켜고 1~2분 뒤 처음 돌아요).</p>}
          </> : <p>이 서버는 DB 정보를 보내지 않았어요.</p>}
        </section>; })()}
      <div className="admin-stats">{[['전체 회원',overview.members.total_users],['오늘 가입',overview.members.new_users],['활성 회원',overview.members.active_users],['회원 보유 칩',overview.members.total_chips],['열린 포커 방',overview.openRooms],['답변 대기 문의',overview.openInquiries],['처리 전 오류 신고',overview.openErrorReports ?? 0]].map(([title,value]) => <section key={String(title)}><p>{String(title)}</p><strong>{display(value)}</strong></section>)}</div>
      <div className="admin-grid">{Object.entries(games).map(([key,label]) => { const item=overview.games.find((row) => row.game_type===key); return <section key={key}><h2>{label}</h2><p>오늘 진행 {display(item?.today_rounds ?? 0)}판</p><p>진행 중 {display(item?.in_progress ?? 0)}판</p></section>; })}</div>
    </>}
    {tab==='users' && <>
      <form className="admin-filters" onSubmit={(e) => { e.preventDefault(); setPage(0); setSelected(undefined); setQuery(new URLSearchParams({search}).toString()); }}>
        <label className="field">아이디·닉네임<input value={search} maxLength={50} onChange={(e) => setSearch(e.target.value)} /></label><button className="primary">검색</button>
      </form>
      {users && <><div className="admin-table-wrap"><table><thead><tr><th>번호</th><th>아이디 / 닉네임</th><th>상태 / 권한</th><th>잔액</th><th>가입일 (한국 시간)</th><th>상세</th></tr></thead>
        <tbody>{users.items.map((user) => <tr key={user.id}><td>{user.id}</td><td>@{user.login_id}<br />{user.nickname}</td><td>{STATUS_LABELS[user.status] ?? user.status}<br />{user.role}</td><td>{display(user.chip_balance)}칩</td><td>{time(user.created_at)}</td><td><button type="button" className="cancel" disabled={selecting} onClick={() => void selectMember(user.id)}>조회·잔액 수정</button></td></tr>)}</tbody></table></div>
        {!users.items.length && <p>검색 결과가 없어요.</p>}{pagination(users)}</>}
      {selected && <section className="admin-member"><h2>@{selected.login_id} · {selected.nickname}</h2><p>회원 번호 {selected.id} · {STATUS_LABELS[selected.status] ?? selected.status} · {selected.role}</p>
        <div className="admin-tabs"><button className="cancel" onClick={() => showHistory('transactions',selected)}>칩 거래 보기</button><button className="cancel" onClick={() => showHistory('games',selected)}>게임 기록 보기</button>
          <button className="cancel" onClick={() => { const id=selected.id; switchTab('messages'); setMessageTarget(id); }}>메시지 보내기</button>
          <button className="cancel" disabled={selecting} onClick={() => void selectMember(selected.id)}>회원 다시 조회</button></div>
        <BalanceEditor key={selected.id} user={selected} onSaved={(fresh) => { setSelected(fresh); setUsers((old) => old && {...old,items:old.items.map((row) => row.id===fresh.id ? fresh:row)}); }} />
        {selected.status !== 'WITHDRAWN' && <TopUpBonusEditor key={`top-up-${selected.id}`} user={selected} onSaved={setSelected} />}
        <StatusEditor key={`status-${selected.id}-${selected.status}`} user={selected} onSaved={(fresh) => { setSelected(fresh);
          // 탈퇴 처리한 회원은 목록에서 바로 뺀다(서버 목록도 탈퇴 회원을 돌려주지 않는다).
          setUsers((old) => old && (fresh.status === 'WITHDRAWN'
            ? {...old,total:Math.max(0,old.total-1),items:old.items.filter((row) => row.id!==fresh.id)}
            : {...old,items:old.items.map((row) => row.id===fresh.id ? fresh:row)})); }} />
      </section>}
    </>}
    {tab==='messages' && <>
      <MessageComposer key={messageTarget ?? 'new'} initialUserId={messageTarget} onSent={() => { setPage(0); setVersion((v) => v+1); }} />
      {list && <><h2 className="admin-sent-title">보낸 메시지</h2>
        <div className="admin-table-wrap"><table><thead><tr><th>번호 / 보낸 관리자</th><th>일시 (한국 시간)</th><th>받는 사람</th><th>제목 / 내용</th><th>칩</th><th>읽음 / 받기</th></tr></thead>
          <tbody>{list.items.map((row) => <tr key={String(row.id)}><td>#{display(row.id)}<br />@{display(row.admin_login_id)}</td><td>{time(row.created_at)}</td>
            <td>{row.audience==='ALL' ? '전체' : `@${display(row.target_login_id)} (회원 ${display(row.target_user_id)})`}<br />{display(row.recipients)}명</td>
            <td><strong>{display(row.title)}</strong><br /><span className="admin-message-body">{display(row.body)}</span></td><td>{display(row.chip_amount)}</td>
            <td>{display(row.read_count)} / {Number(row.chip_amount) > 0 ? display(row.claimed_count) : '—'}</td></tr>)}</tbody></table></div>
        {!list.items.length && <p>보낸 메시지가 없어요.</p>}{pagination(list)}</>}
    </>}
    {tab==='inquiries' && <>
      <div className="admin-tabs" role="group" aria-label="문의 상태">{(Object.keys(statuses) as InquiryStatus[]).map((key) => {
        const current = (new URLSearchParams(query).get('status') ?? 'OPEN') === key;
        return <button type="button" key={key} className={current ? 'primary':'cancel'} aria-pressed={current} disabled={loading} onClick={() => { setPage(0); setQuery(new URLSearchParams({status:key}).toString()); }}>{statuses[key]}</button>;
      })}</div>
      {list && <><p className="admin-note">답변 대기는 오래된 문의부터 보여요. 답하거나 고치면 회원 메시지함에 알림이 가요. 답변 없이 닫으면 알림 없이 답변 대기에서 빠져요.</p>
        <ul className="admin-inquiries">{list.items.map((row) => <li key={String(row.id)}>
          <p className="inquiry-head"><strong>#{display(row.id)} {display(row.title)}</strong><span className={row.answer ? 'badge' : row.ignored_at ? 'badge closed' : 'badge pending'}>{row.answer ? '답변 완료' : row.ignored_at ? '닫음' : '답변 대기'}</span></p>
          <p className="admin-note">@{display(row.login_id)} · {display(row.nickname)} (회원 {display(row.user_id)}{row.user_status==='ACTIVE' ? '' : ' · 탈퇴'}) · {time(row.created_at)}</p>
          <p className="inquiry-body">{display(row.body)}</p>
          {row.answer != null && <p className="admin-note">답변 @{display(row.answered_by_login_id)} · {time(row.answered_at)}</p>}
          {row.ignored_at != null && <p className="admin-note">답변 없이 닫음 @{display(row.ignored_by_login_id)} · {time(row.ignored_at)} · 답하면 다시 답변 완료가 돼요</p>}
          <AnswerEditor key={`${String(row.id)}-${String(row.answered_at)}`} id={Number(row.id)} initial={row.answer == null ? '' : String(row.answer)} onSaved={() => setVersion((v) => v+1)} />
          {row.answer == null && <IgnoreButton key={`ignore-${String(row.id)}-${String(row.ignored_at)}`} id={Number(row.id)} ignored={row.ignored_at != null} onSaved={() => setVersion((v) => v+1)} />}
        </li>)}</ul>
        {!list.items.length && <p>문의가 없어요.</p>}{pagination(list)}</>}
    </>}
    {tab==='notices' && <NoticeAdmin />}
    {tab==='errors' && <>
      <div className="admin-tabs" role="group" aria-label="오류 신고 상태">{(Object.keys(reportStatuses) as ReportStatus[]).map((key) => {
        const current = (new URLSearchParams(query).get('status') ?? 'OPEN') === key;
        return <button type="button" key={key} className={current ? 'primary':'cancel'} aria-pressed={current} disabled={loading} onClick={() => { setPage(0); setQuery(new URLSearchParams({status:key}).toString()); }}>{reportStatuses[key]}</button>;
      })}</div>
      {list && <><p className="admin-note">회원이 화면 아래 "오류 신고"로 남긴 신고예요. 최신 순이고, 신고 직전 브라우저가 모은 화면 오류가 함께 와요.</p>
        <ul className="admin-inquiries">{list.items.map((row) => { const lines = parseClientErrors(row.client_errors); return <li key={String(row.id)}>
          <p className="inquiry-head"><strong>#{display(row.id)} {display(row.route)}</strong><span className={row.resolved_at ? 'badge' : 'badge pending'}>{row.resolved_at ? '처리 완료' : '처리 전'}</span></p>
          <p className="admin-note">@{display(row.login_id)} · {display(row.nickname)} (회원 {display(row.user_id)}) · {time(row.created_at)} · {display(row.app_version)}</p>
          <p className="inquiry-body">{display(row.message)}</p>
          <p className="admin-note report-agent">{display(row.user_agent)}</p>
          {lines.length > 0 ? <details className="report-errors"><summary>화면 오류 {lines.length}줄</summary><ol>{lines.map((line, i) => <li key={i}>{line}</li>)}</ol></details>
            : <p className="admin-note">함께 온 화면 오류 없음</p>}
          {row.resolved_at != null && <p className="admin-note">처리 완료 @{display(row.resolved_by_login_id)} · {time(row.resolved_at)}</p>}
          {Number(row.image_count) > 0 && <div className="report-thumbs">{Array.from({ length: Number(row.image_count) }, (_, i) => i + 1).map((position) =>
            <a key={position} className="report-thumb" href={reportImageUrl(Number(row.id), position)} target="_blank" rel="noreferrer">
              <img src={reportImageUrl(Number(row.id), position)} alt={`신고 #${display(row.id)} 사진 ${position}`} loading="lazy" /></a>)}</div>}
          <ResolveButton key={`resolve-${String(row.id)}-${String(row.resolved_at)}`} id={Number(row.id)} resolved={row.resolved_at != null} onSaved={() => setVersion((v) => v+1)} />
        </li>; })}</ul>
        {!list.items.length && <p>오류 신고가 없어요.</p>}{pagination(list)}</>}
    </>}
    {(tab==='games' || tab==='transactions') && <>
      <form className="admin-filters" onSubmit={(e) => { e.preventDefault(); setPage(0); const params = new URLSearchParams(); for (const [key,value] of Object.entries(filter)) if(value) params.set(key,value); setQuery(params.toString()); }}>
        <label className="field">회원 번호<input inputMode="numeric" value={filter.userId} onChange={(e) => setFilter({...filter,userId:e.target.value})} /></label>
        <label className="field">게임<select value={filter.game} onChange={(e) => setFilter({...filter,game:e.target.value})}><option value="">전체</option>{Object.entries(games).map(([key,label]) => <option key={key} value={key}>{label}</option>)}</select></label>
        <label className="field">시작일<input type="date" value={filter.from} onChange={(e) => setFilter({...filter,from:e.target.value})} /></label>
        <label className="field">종료일<input type="date" value={filter.to} onChange={(e) => setFilter({...filter,to:e.target.value})} /></label>
        <button className="primary">조회</button>
      </form>
      {list && <><p className="admin-note">{tab==='games' ? '베팅 항목별 기록입니다. 블랙잭은 한 판에 여러 항목이 있을 수 있어요.':'베팅 관련 게임만 게임 필터에 포함돼요. 초기 지급·충전·관리자 수정은 전체에서 확인해 주세요.'}</p>
        <div className="admin-table-wrap"><table><thead><tr><th>번호 / 회원</th><th>일시 (한국 시간)</th><th>게임 / 판</th>{tab==='games' ? <><th>베팅 / 지급</th><th>베팅 위치 / 결과</th></> : <><th>종류</th><th>증감 / 잔액</th><th>수정 관리자 / 사유</th></>}</tr></thead>
          <tbody>{list.items.map((row) => <tr key={String(row.id)} className={tab==='games' ? `outcome-${outcomeTone(row.outcome)}` : undefined}><td>#{display(row.id)}<br />@{display(row.login_id)} (회원 {display(row.user_id)}){tab==='games' && <><br /><span className="admin-note" title="이 베팅이 끝났을 때(진행 중이면 지금까지 마지막 거래 직후) 잔액">당시 잔액 {row.balance_at_time == null ? '—' : `${display(row.balance_at_time)}칩`}</span></>}</td><td>{time(row.created_at)}</td><td>{games[String(row.game_type)] ?? '—'}<br />{display(row.round_id)}</td>
            {tab==='games' ? <><td>{display(row.stake_amount)} / {display(row.payout_amount)}</td><td>{betPlace(row.target, row.target === 'CRASH' ? row.crash_cashout : row.roulette_spots)}<br /><span className="outcome-badge">{betOutcome(row.outcome)}</span></td></>
              : <><td>{types[String(row.type)] ?? display(row.type)}</td><td>{display(row.amount)} / {display(row.balance_after)}</td><td>{row.admin_login_id ? '@'+String(row.admin_login_id):'—'}<br />{display(row.reason)}{row.balance_before != null && <><br />수정 전 {display(row.balance_before)}</>}</td></>}</tr>)}</tbody></table></div>
        {!list.items.length && <p>조회 결과가 없어요.</p>}{pagination(list)}</>}
    </>}
  </div>;
}
