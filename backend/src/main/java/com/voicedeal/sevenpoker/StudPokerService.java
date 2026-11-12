package com.voicedeal.sevenpoker;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.card.CardStack;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.poker.PokerRoomService;
import com.voicedeal.poker.PokerTableRepository;
import com.voicedeal.poker.PokerTableRepository.Room;
import com.voicedeal.poker.PokerTableRepository.SeatRow;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 세븐 포커와 하이로우가 같이 쓰는 초이스·베팅(백엔드 점검 3-2). 방·판 처리는 {@link PokerRoomService}에 있고,
 * 하이로우는 여기에 선언 단계만 더한다.
 *
 * @param <R> 판 엔진(세븐 포커·하이로우)
 * @param <S> 판 엔진의 저장 상태
 * @param <V> 방 화면 응답
 */
public abstract class StudPokerService<R extends StudRound, S, V> extends PokerRoomService<R, S, V> {

	/** 처음 받은 4장(0~3) 중 버릴 카드와 공개할 카드. */
	public record ChoiceRequest(UUID requestId, Integer discard, Integer open) {
	}

	/** expectedVersion은 클라이언트가 마지막으로 받은 판 버전이다. */
	public record ActionRequest(UUID requestId, SevenPokerAction action, Long expectedVersion) {
	}

	protected StudPokerService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			PokerTableRepository poker, ChipTransactionRepository transactions, ObjectMapper mapper,
			SevenPokerNotifier notifier, Game game, Class<V> viewType, Class<S> stateType) {
		super(users, requests, sessions, poker, transactions, mapper, notifier, game, viewType, stateType);
	}

	/** 모두 앤티를 내고 4장씩 받는 새 판. */
	protected abstract R dealRound(List<Long> stacks, CardStack deck);

	@Override
	protected final R deal(Room room, List<SeatRow> seats, List<Long> stacks, CardStack deck) {
		return dealRound(stacks, deck);
	}

	@Override
	protected final boolean canPlay(long balance) {
		return balance >= SevenPokerRules.ANTE;
	}

	// --- 판 ---

	@Transactional
	public V choose(long userId, long roundId, ChoiceRequest request) {
		requireRequestId(request.requestId());
		Integer discard = request.discard();
		Integer open = request.open();
		if (discard == null || open == null || discard < 0 || open < 0 || discard >= SevenPokerRules.FIRST_CARDS
				|| open >= SevenPokerRules.FIRST_CARDS || discard.equals(open)) {
			throw ApiException.badRequest("INVALID_CHOICE", "버릴 카드와 공개할 카드를 0~3 중 서로 다르게 골라 주세요.");
		}
		String action = game.type() + "_CHOICE";
		String hash = RequestHash.of(action, "round=" + roundId, "discard=" + discard, "open=" + open);
		Room room = lockRoomOf(roundId);
		GameSessionRepository.Round row = lockRound(roundId);
		lockUser(userId);
		var replayed = replay(userId, request.requestId(), action, hash);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Hand<R> hand = requireInProgress(row);
		int seat = requireSeat(hand, userId);
		if (hand.round.phase() != StudRound.Phase.CHOICE) {
			throw ApiException.conflict("CHOICE_CLOSED", "카드를 고르는 시간이 끝났습니다.");
		}
		if (hand.round.hasChosen(seat)) {
			throw ApiException.conflict("ALREADY_CHOSEN", "이미 카드를 골랐습니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), action, hash);
		hand.timedOut.remove(seat);
		hand.round.choose(seat, discard, open, hand.deck);
		// 초이스 마감은 모두에게 같다. 모두 골라 베팅이 시작될 때만 차례 마감을 새로 잡는다.
		afterChange(room, hand, hand.round.phase() == StudRound.Phase.CHOICE ? null : game.betSeconds());
		notifier.handChanged(room.id());
		V response = view(request.requestId(), room, userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	@Transactional
	public V act(long userId, long roundId, ActionRequest request) {
		requireRequestId(request.requestId());
		if (request.action() == null || request.expectedVersion() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, action, expectedVersion이 필요합니다.");
		}
		SevenPokerAction action = request.action();
		String type = game.type() + "_ACTION";
		String hash = RequestHash.of(type, "round=" + roundId, "action=" + action,
				"expectedVersion=" + request.expectedVersion());
		Room room = lockRoomOf(roundId);
		GameSessionRepository.Round row = lockRound(roundId);
		long balance = lockUser(userId);
		var replayed = replay(userId, request.requestId(), type, hash);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Hand<R> hand = requireInProgress(row);
		if (row.version() != request.expectedVersion()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		int seat = requireSeat(hand, userId);
		if (!hand.round.allowedActions(seat).contains(action)) {
			throw ApiException.conflict("ACTION_NOT_ALLOWED", "지금은 할 수 없는 행동입니다.");
		}
		long put = hand.round.amountFor(seat, action);
		if (balance < put) {
			throw new IllegalStateException("balance " + balance + " below engine stack for user " + userId);
		}

		long actionRequestId = requests.begin(userId, request.requestId(), type, hash);
		if (put > 0) {
			long betId = poker.bets(roundId).get(hand.players.get(seat).sessionPlayerId()).id();
			debit(userId, actionRequestId, betId, put, balance);
		}
		hand.timedOut.remove(seat);
		hand.round.act(seat, action, hand.deck);
		afterChange(room, hand, game.betSeconds());
		notifier.handChanged(room.id());
		V response = view(request.requestId(), room, userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	// --- 서버 시간 처리 ---

	/** 초이스 중이면 아직 고르지 않은 사람 모두, 베팅 중이면 차례인 사람이 시간 초과다. */
	@Override
	protected void timeout(Hand<R> hand) {
		if (hand.round.phase() == StudRound.Phase.CHOICE) {
			for (int seat = 0; seat < hand.players.size(); seat++) {
				if (!hand.round.hasChosen(seat)) {
					hand.timedOut.add(seat);
				}
			}
			hand.round.timeoutChoice(hand.deck);
		}
		else {
			hand.timedOut.add(hand.round.actor());
			hand.round.timeout(hand.deck);
		}
	}

	@Override
	protected void foldLeaving(Hand<R> hand, Set<Long> leaving) {
		R round = hand.round;
		while (round.phase() == StudRound.Phase.BETTING
				&& leaving.contains(hand.players.get(round.actor()).sessionPlayerId())) {
			round.act(round.actor(), SevenPokerAction.DIE, hand.deck);
		}
	}
}
