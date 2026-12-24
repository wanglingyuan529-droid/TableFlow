package com.tableflow.service;

import com.tableflow.domain.Restaurant.Board;
import com.tableflow.domain.Restaurant.CallView;
import com.tableflow.domain.Restaurant.Category;
import com.tableflow.domain.Restaurant.ChangeInput;
import com.tableflow.domain.Restaurant.CommandResult;
import com.tableflow.domain.Restaurant.DiningTable;
import com.tableflow.domain.Restaurant.Feature;
import com.tableflow.domain.Restaurant.IssuedTicket;
import com.tableflow.domain.Restaurant.LinkedTables;
import com.tableflow.domain.Restaurant.MergeGroup;
import com.tableflow.domain.Restaurant.MergedTable;
import com.tableflow.domain.Restaurant.Screen;
import com.tableflow.domain.Restaurant.TableOption;
import com.tableflow.domain.Restaurant.TableOptions;
import com.tableflow.domain.Restaurant.TableStatus;
import com.tableflow.domain.Restaurant.Ticket;
import com.tableflow.domain.Restaurant.TicketInput;
import com.tableflow.domain.Restaurant.TicketStatus;
import com.tableflow.domain.Restaurant.TicketView;
import com.tableflow.repository.RestaurantMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class RestaurantService {

    private final RestaurantMapper mapper;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final long holdSeconds;
    private final SecureRandom random = new SecureRandom();

    public RestaurantService(RestaurantMapper mapper, Clock clock, ApplicationEventPublisher events,
                             @Value("${tableflow.hold-seconds}") long holdSeconds) {
        if (holdSeconds < 1) {
            throw new IllegalArgumentException("tableflow.hold-seconds 必须大于零");
        }
        this.mapper = mapper;
        this.clock = clock;
        this.events = events;
        this.holdSeconds = holdSeconds;
    }

    @Transactional
    public IssuedTicket issue(String requestId, TicketInput input) {
        return issue(requestId, input, false);
    }

    @Transactional
    public IssuedTicket issueSimulated(String requestId, TicketInput input) {
        return issue(requestId, input, true);
    }

    private IssuedTicket issue(String requestId, TicketInput input, boolean simulated) {
        Needs needs = validate(input);
        Command command = begin(requestId, simulated ? "issue-simulated" : "issue", needs);
        if (command.previous() != null) {
            return issued(replayedTicket(command));
        }
        return issued(saveNewTicket(command, needs, now(), simulated));
    }

    @Transactional
    public IssuedTicket directSeat(String requestId, TicketInput input, String tableCode) {
        Needs needs = validate(input);
        String code = requireTableCode(tableCode);
        Command command = begin(requestId, "direct-seat", needs, code);
        if (command.previous() != null) {
            return issued(replayedTicket(command));
        }
        Instant now = now();
        Ticket ticket = insertTicket(needs, now, false);
        Ticket seated = assignNew(ticket, code, now, true);
        save(command, seated.id());
        return issued(seated);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TicketView customerTicket(String id, String accessToken) {
        if (accessToken == null) {
            throw ticketMissing();
        }
        return view(findTicket(id, accessToken));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IssuedTicket customerReplacement(String id, String accessToken) {
        if (accessToken == null) {
            throw ticketMissing();
        }
        Ticket previous = findTicket(id, accessToken);
        if (previous.replacedBy() == null) {
            throw ticketMissing();
        }
        Ticket latest = findTicket(previous.replacedBy(), null);
        while (latest.replacedBy() != null) {
            latest = findTicket(latest.replacedBy(), null);
        }
        return issued(latest);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TicketView staffTicket(String id) {
        return view(findTicket(id, null));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TrackingCode trackingCode(String id, String accessToken) {
        return new TrackingCode(trackingKey(findTicket(id, accessToken)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TicketProgress trackingProgress(String id, String key) {
        Ticket ticket = findTicket(id, null);
        if (key == null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),
                trackingKey(ticket).getBytes(StandardCharsets.UTF_8))) {
            throw ticketMissing();
        }
        while (ticket.replacedBy() != null) {
            ticket = findTicket(ticket.replacedBy(), null);
        }
        TicketView snapshot = view(ticket);
        return new TicketProgress(snapshot.number(), snapshot.category(), snapshot.status(), snapshot.aheadCount(),
                snapshot.tableCodes(), snapshot.holdUntil(), now());
    }

    private String trackingKey(Ticket ticket) {
        String digest = fingerprint(new Object[]{"tableflow-ticket-progress", ticket.id(), ticket.accessToken()});
        return Base64.getUrlEncoder().withoutPadding().encodeToString(HexFormat.of().parseHex(digest));
    }

    public record TrackingCode(String key) {
    }

    public record TicketProgress(String number, Category category, TicketStatus status, int aheadCount,
                                 List<String> tableCodes, Instant holdUntil, Instant serverTime) {
    }

    @Transactional
    public IssuedTicket changeTicket(String id, String accessToken, String requestId, ChangeInput input) {
        Needs needs = validate(new TicketInput(input.partySize(), input.required(), input.preferred(), input.note()));
        Command command = start(requestId, "change", id, needs, input.confirmCategoryChange());
        Ticket ticket = findTicket(id, accessToken);
        command = checkReplay(command);
        if (command.previous() != null) {
            return issued(replayedTicket(command));
        }
        requireStatus(ticket, TicketStatus.WAITING, "叫号后不能修改本次用餐需求");
        Category nextCategory = Category.forPartySize(needs.size());
        if (ticket.category() != nextCategory) {
            if (!input.confirmCategoryChange()) {
                throw new BusinessException(409, "CATEGORY_CHANGE_REQUIRED",
                        "人数已跨类别，确认后将重新取号并排到新队列末尾",
                        Map.of("category", nextCategory.name()));
            }
            Ticket replacement = saveNewTicket(command, needs, now(), ticket.simulated());
            mapper.updateTicket(ticket.ended(TicketStatus.CANCELLED, null, replacement.id()));
            return issued(replacement);
        }
        Ticket changed = ticket.withNeeds(needs.size(), needs.required(), needs.preferred(), needs.note());
        mapper.updateTicket(changed);
        save(command, changed.id());
        return issued(changed);
    }

    @Transactional
    public TicketView cancel(String id, String accessToken, String requestId) {
        Command command = start(requestId, "cancel", id);
        Ticket ticket = findTicket(id, accessToken);
        command = checkReplay(command);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }
        if (ticket.status() == TicketStatus.CALLED) {
            Instant now = now();
            requireActiveCall(ticket, now);
            release(ticket, TicketStatus.CANCELLED, now);
        } else {
            requireStatus(ticket, TicketStatus.WAITING, "当前号码无法取消");
            mapper.updateTicket(ticket.ended(TicketStatus.CANCELLED, null, null));
        }
        save(command, ticket.id());
        return view(findTicket(ticket.id(), null));
    }

    @Transactional
    public IssuedTicket requeue(String id, String requestId) {
        Command command = begin(requestId, "requeue", id);
        if (command.previous() != null) {
            return issued(replayedTicket(command));
        }
        Ticket ticket = findTicket(id, null);
        requireStatus(ticket, TicketStatus.NO_SHOW, "只有已过号的顾客可以重新取号");
        if (ticket.replacedBy() != null) {
            throw conflict("ALREADY_REQUEUED", "该号码已经重新取号");
        }
        Needs needs = new Needs(ticket.partySize(), ticket.requiredFeatures(), ticket.preferredFeatures(), ticket.note());
        Ticket replacement = saveNewTicket(command, needs, now(), ticket.simulated());
        mapper.updateTicket(ticket.ended(TicketStatus.NO_SHOW, null, replacement.id()));
        return issued(replacement);
    }

    @Transactional
    public TicketView call(String id, String tableCode, String requestId) {
        String code = requireTableCode(tableCode);
        Command command = begin(requestId, "call", id, code);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }
        Ticket called = assignNew(findTicket(id, null), code, now(), false);
        save(command, called.id());
        return view(called);
    }

    @Transactional
    public TicketView mergeAndCall(String id, String requestId, List<String> tableCodes) {
        List<String> chosen = validateMergeSelection(tableCodes, 2);
        Command command = begin(requestId, "merge-call", id, chosen);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }
        Ticket ticket = findTicket(id, null);
        requireStatus(ticket, TicketStatus.WAITING, "该号码已不在候位队列，请刷新后重试");
        List<DiningTable> tables = chosen.stream().map(this::findTable).toList();
        for (DiningTable table : tables) {
            if (table.status() != TableStatus.AVAILABLE) {
                throw conflict("MERGE_UNAVAILABLE", table.code() + " 桌当前无法使用，请重新选桌");
            }
        }
        if (tables.stream().mapToInt(DiningTable::capacity).sum() < ticket.partySize()) {
            throw conflict("MERGE_CAPACITY", "所选桌位的座位总数不足");
        }
        TableMatcher.earlierForMerge(ticket, tables, mapper.activeTickets()).ifPresent(earlier -> {
            throw new BusinessException(409, "EARLIER_TICKET", "请先服务 " + TableMatcher.number(earlier) + " 号",
                    Map.of("number", TableMatcher.number(earlier), "date", earlier.businessDate().toString()));
        });
        Instant now = now();
        Ticket called = ticket.called(chosen.getFirst(), now, now.plusSeconds(holdSeconds));
        mapper.insertMergedAllocation(id, chosen, now, UUID.randomUUID().toString());
        changeStatuses(chosen, TableStatus.RESERVED);
        mapper.updateTicket(called);
        mapper.recordCall(id);
        save(command, id);
        return view(called);
    }

    @Transactional
    public TicketView move(String id, String tableCode, String requestId) {
        String code = requireTableCode(tableCode);
        Command command = begin(requestId, "move", id, code);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }
        Ticket ticket = findTicket(id, null);
        requireStatus(ticket, TicketStatus.DINING, "只有用餐中的号码可以换桌");
        requireEligible(TableMatcher.assessMove(ticket, findTable(code), mapper.waitingTickets(ticket.category())));
        Instant now = now();
        endAllocation(ticket.id(), now, TableStatus.CLEANING);
        mapper.insertAllocation(ticket.id(), code, now, now);
        mapper.updateTableStatus(code, TableStatus.OCCUPIED);
        Ticket moved = ticket.seated(code, ticket.seatedAt());
        mapper.updateTicket(moved);
        save(command, id);
        return view(moved);
    }

    @Transactional
    public TicketView recall(String id, String requestId) {
        Command command = begin(requestId, "recall", id);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }
        Ticket ticket = findTicket(id, null);
        Instant now = now();
        requireActiveCall(ticket, now);
        Ticket recalled = ticket.called(ticket.tableCode(), now, ticket.holdUntil());
        mapper.updateTicket(recalled);
        mapper.recordCall(id);
        save(command, recalled.id());
        return view(recalled);
    }

    @Transactional
    public TicketView seat(String id, String tableCode, String requestId) {
        Command command = begin(requestId, "seat", id, tableCode);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }
        Ticket ticket = findTicket(id, null);
        Instant now = now();
        Ticket seated;
        if (ticket.status() == TicketStatus.WAITING) {
            seated = assignNew(ticket, requireTableCode(tableCode), now, true);
        } else {
            requireActiveCall(ticket, now);
            List<String> reservedTables = mapper.activeTableCodes(ticket.id());
            if (tableCode != null && !reservedTables.contains(requireTableCode(tableCode))) {
                throw conflict("TABLE_MISMATCH", "该号码已保留其他餐桌，请按保留桌位确认");
            }
            seated = ticket.seated(ticket.tableCode(), now);
            mapper.seatAllocation(ticket.id(), now);
            changeStatuses(reservedTables, TableStatus.OCCUPIED);
            mapper.updateTicket(seated);
        }
        save(command, seated.id());
        return view(seated);
    }

    @Transactional
    public TicketView depart(String id, String requestId) {
        Command command = begin(requestId, "depart", id);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }
        Ticket ticket = findTicket(id, null);
        requireStatus(ticket, TicketStatus.DINING, "只有用餐中的号码可以登记离店");
        Instant now = now();
        Ticket completed = ticket.ended(TicketStatus.COMPLETED, now, null);
        endAllocation(ticket.id(), now, TableStatus.CLEANING);
        mapper.updateTicket(completed);
        save(command, completed.id());
        return view(completed);
    }

    @Transactional
    public TicketView splitTables(String groupId, String requestId, List<String> tableCodes) {
        List<String> chosen = validateMergeSelection(tableCodes, 1);
        Command command = begin(requestId, "split-tables", groupId, chosen);
        if (command.previous() != null) {
            return view(replayedTicket(command));
        }

        MergeGroup group = requireMergeGroup(groupId);
        if (group.status() != TableStatus.OCCUPIED) {
            throw conflict("MERGE_NOT_DINING", "用餐中的合桌组才可单独拆桌。");
        }
        if (!group.tableCodes().containsAll(chosen)) {
            throw conflict("MERGE_MEMBERS_CHANGED", "所选桌位已不在当前合桌组，请重新选择。");
        }
        List<String> remaining = group.tableCodes().stream().filter(code -> !chosen.contains(code)).toList();
        if (remaining.isEmpty()) {
            throw conflict("MERGE_NEEDS_REMAINING_TABLE", "请保留至少一张用餐桌，整组离店请使用一键拆桌。");
        }
        Ticket ticket = findTicket(group.ticketId(), null);
        requireStatus(ticket, TicketStatus.DINING, "当前号码已结束用餐，请刷新桌况。");
        releaseMergedTables(group.id(), chosen, now());
        if (remaining.size() == 1 && mapper.unmergeRemainingTable(group.id(), remaining.getFirst()) != 1) {
            throw conflict("MERGE_MEMBERS_CHANGED", "合桌组已变化，请刷新桌况。");
        }
        if (!remaining.contains(ticket.tableCode())) {
            ticket = ticket.seated(remaining.getFirst(), ticket.seatedAt());
            mapper.updateTicket(ticket);
        }
        save(command, ticket.id());
        return view(ticket);
    }

    @Transactional
    public void splitAllTables(String groupId, String requestId) {
        Command command = begin(requestId, "split-all", groupId);
        if (command.previous() != null) {
            return;
        }
        MergeGroup group = requireMergeGroup(groupId);
        Instant finishedAt = now();
        if (group.status() == TableStatus.OCCUPIED) {
            Ticket ticket = findTicket(group.ticketId(), null);
            requireStatus(ticket, TicketStatus.DINING, "当前号码已结束用餐，请刷新桌况。");
            mapper.updateTicket(ticket.ended(TicketStatus.COMPLETED, finishedAt, null));
        } else if (group.status() != TableStatus.CLEANING) {
            throw conflict("MERGE_NOT_READY_TO_CLEAN", "已保留的合桌请通过取消叫号释放。");
        }
        releaseMergedTables(group.id(), group.tableCodes(), finishedAt);
        save(command, group.ticketId());
    }

    private MergeGroup requireMergeGroup(String groupId) {
        List<MergedTable> rows = mapper.mergeMembers(groupId);
        if (rows.size() < 2 || rows.stream().anyMatch(row -> row.status() != rows.getFirst().status())) {
            throw conflict("MERGE_GROUP_CHANGED", "合桌组已解除或桌况已变化，请刷新后重试。");
        }
        return mergeGroup(rows);
    }

    private void releaseMergedTables(String groupId, List<String> codes, Instant finishedAt) {
        if (mapper.releaseMergedTables(groupId, codes, finishedAt) != codes.size()) {
            throw conflict("MERGE_MEMBERS_CHANGED", "合桌组已变化，请重新选择。");
        }
        changeStatuses(codes, TableStatus.AVAILABLE);
    }

    private static MergeGroup mergeGroup(List<MergedTable> rows) {
        MergedTable first = rows.getFirst();
        return new MergeGroup(first.groupId(), first.ticketId(), first.status(),
                rows.stream().map(MergedTable::code).toList());
    }

    @Transactional
    public DiningTable clean(String code, String requestId) {
        return changeTableState(code, requestId, "clean", TableStatus.CLEANING, TableStatus.AVAILABLE);
    }

    @Transactional
    public DiningTable setDisabled(String code, boolean disabled, String requestId) {
        TableStatus expected = disabled ? TableStatus.AVAILABLE : TableStatus.DISABLED;
        TableStatus next = disabled ? TableStatus.DISABLED : TableStatus.AVAILABLE;
        return changeTableState(code, requestId, disabled ? "disable" : "enable", expected, next);
    }

    @Transactional
    @Scheduled(fixedDelayString = "${tableflow.expire-interval-ms}")
    public void expireReservations() {
        mapper.lockWrites();
        Instant now = now();
        List<Ticket> expired = mapper.expiredCalls(now);
        for (Ticket ticket : expired) {
            release(ticket, TicketStatus.NO_SHOW, now);
        }
        if (!expired.isEmpty()) {
            events.publishEvent(new RestaurantChanged());
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Board board() {
        List<DiningTable> tables = mapper.tables();
        Map<Category, Integer> waiting = new EnumMap<>(Category.class);
        List<TicketView> tickets = mapper.activeTickets().stream().map(ticket -> {
            int ahead = 0;
            if (ticket.status() == TicketStatus.WAITING) {
                ahead = waiting.getOrDefault(ticket.category(), 0);
                waiting.put(ticket.category(), ahead + 1);
            }
            return view(ticket, ahead);
        }).toList();
        Instant now = now();
        Instant openingToday = LocalDate.ofInstant(now, clock.getZone())
                .atStartOfDay(clock.getZone()).toInstant();
        List<TicketView> noShows = mapper.recentNoShows(openingToday).stream()
                .map(ticket -> view(ticket, 0)).toList();
        List<MergeGroup> groups = mapper.mergedTables().stream()
                .collect(Collectors.groupingBy(MergedTable::groupId, LinkedHashMap::new, Collectors.toList()))
                .values().stream().filter(rows -> rows.size() > 1).map(RestaurantService::mergeGroup).toList();
        List<LinkedTables> links = groups.stream().flatMap(group -> group.tableCodes().stream().skip(1)
                .map(code -> new LinkedTables(group.tableCodes().getFirst(), code))).toList();
        return new Board(tables, tickets, now, noShows, links, groups);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Screen screen() {
        Instant now = now();
        List<Ticket> active = mapper.activeTickets();
        List<CallView> calls = active.stream()
                .filter(ticket -> ticket.status() == TicketStatus.CALLED && ticket.holdUntil().isAfter(now))
                .map(ticket -> new CallView(TableMatcher.number(ticket), ticket.businessDate(),
                        ticket.tableCode(), ticket.calledAt(), ticket.holdUntil(), currentTableCodes(ticket),
                        mapper.lastCallId(ticket.id())))
                .sorted(Comparator.comparing(CallView::calledAt).reversed()
                        .thenComparing(Comparator.comparingLong(CallView::callId).reversed())
                        .thenComparing(CallView::number))
                .toList();
        Map<Category, Long> counts = new EnumMap<>(Category.class);
        for (Category category : Category.values()) {
            counts.put(category, 0L);
        }
        for (Ticket ticket : active) {
            if (ticket.status() == TicketStatus.WAITING) {
                counts.merge(ticket.category(), 1L, Long::sum);
            }
        }
        return new Screen(calls, counts, now);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TableOptions options(String id) {
        Ticket ticket = findTicket(id, null);
        List<DiningTable> tables = mapper.tables();
        List<Ticket> waiting = mapper.waitingTickets(ticket.category());
        if (ticket.status() == TicketStatus.DINING) {
            return TableMatcher.moveOptions(ticket, tables, waiting);
        }
        return TableMatcher.options(ticket, tables, waiting);
    }

    private List<String> validateMergeSelection(List<String> codes, int minimum) {
        if (codes == null || codes.size() < minimum || codes.size() > 255
                || codes.stream().anyMatch(code -> code == null || code.isBlank())) {
            throw new BusinessException(400, "INVALID_MERGE_SELECTION", "请选择至少 " + minimum + " 张餐桌。");
        }
        List<String> chosen = codes.stream().map(this::requireTableCode).sorted().toList();
        if (Set.copyOf(chosen).size() != chosen.size()) {
            throw new BusinessException(400, "INVALID_MERGE_SELECTION", "每张餐桌只能选一次。");
        }
        return chosen;
    }

    private Ticket assignNew(Ticket ticket, String code, Instant now, boolean seatImmediately) {
        requireStatus(ticket, TicketStatus.WAITING, "该号码已不在候位队列，请刷新后重试");
        DiningTable table = findTable(code);
        TableOption option = TableMatcher.assess(ticket, table, mapper.waitingTickets(ticket.category()));
        requireEligible(option);

        Ticket updated;
        if (seatImmediately) {
            updated = ticket.seated(code, now);
            mapper.insertAllocation(ticket.id(), code, now, now);
            mapper.updateTableStatus(code, TableStatus.OCCUPIED);
        } else {
            updated = ticket.called(code, now, now.plusSeconds(holdSeconds));
            mapper.insertAllocation(ticket.id(), code, now, null);
            mapper.updateTableStatus(code, TableStatus.RESERVED);
            mapper.recordCall(ticket.id());
        }
        mapper.updateTicket(updated);
        return updated;
    }

    private void requireEligible(TableOption option) {
        if (!option.eligible()) {
            if (option.firstEligibleNumber() != null) {
                throw new BusinessException(409, "EARLIER_TICKET", option.reasons().getFirst(),
                        Map.of("number", option.firstEligibleNumber(), "date", option.firstEligibleDate().toString()));
            }
            throw conflict("TABLE_UNAVAILABLE", String.join("，", option.reasons()));
        }
    }

    private DiningTable changeTableState(String tableCode, String requestId, String action,
                                         TableStatus expected, TableStatus next) {
        String code = requireTableCode(tableCode);
        Command command = begin(requestId, action, code);
        DiningTable current = findTable(code);
        if (command.previous() != null) {
            return current;
        }
        if (current.status() != expected) {
            throw conflict("INVALID_TABLE_STATUS", "当前桌况不支持此操作");
        }
        if (expected == TableStatus.CLEANING) {
            List<String> linked = mapper.linkedTablesToClean(code);
            List<String> codes = linked.isEmpty() ? List.of(code) : linked;
            Instant cleanedAt = now();
            for (String cleanedCode : codes) {
                mapper.recordCleanup(cleanedCode, cleanedAt);
            }
            changeStatuses(codes, next);
        } else {
            mapper.updateTableStatus(code, next);
        }
        save(command, null);
        return findTable(code);
    }

    private void release(Ticket ticket, TicketStatus status, Instant now) {
        endAllocation(ticket.id(), now, TableStatus.AVAILABLE);
        mapper.updateTicket(ticket.ended(status, null, null));
    }

    private void endAllocation(String ticketId, Instant now, TableStatus next) {
        List<String> codes = mapper.activeTableCodes(ticketId);
        mapper.closeAllocation(ticketId, now);
        changeStatuses(codes, next);
    }

    private void changeStatuses(List<String> codes, TableStatus next) {
        for (String code : codes) {
            mapper.updateTableStatus(code, next);
        }
    }

    private List<String> currentTableCodes(Ticket ticket) {
        if (ticket.status() == TicketStatus.CALLED || ticket.status() == TicketStatus.DINING) {
            return mapper.activeTableCodes(ticket.id());
        }
        return ticket.tableCode() == null ? List.of() : List.of(ticket.tableCode());
    }

    private Ticket saveNewTicket(Command command, Needs needs, Instant now, boolean simulated) {
        Ticket ticket = insertTicket(needs, now, simulated);
        save(command, ticket.id());
        return ticket;
    }

    private Ticket insertTicket(Needs needs, Instant now, boolean simulated) {
        Category category = Category.forPartySize(needs.size());
        LocalDate date = LocalDate.ofInstant(now, clock.getZone());
        Integer previous = mapper.sequence(date, category);
        int number = previous == null ? 1 : previous + 1;
        mapper.setSequence(date, category, number);
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Ticket ticket = new Ticket(UUID.randomUUID().toString(), date, category, number, needs.size(),
                needs.required(), needs.preferred(), needs.note(), token, TicketStatus.WAITING,
                now, null, null, null, null, null, null, simulated);
        mapper.insertTicket(ticket);
        return ticket;
    }

    private Ticket findTicket(String id, String accessToken) {
        Ticket ticket = mapper.ticket(id);
        if (ticket == null || accessToken != null && !MessageDigest.isEqual(
                ticket.accessToken().getBytes(StandardCharsets.UTF_8), accessToken.getBytes(StandardCharsets.UTF_8))) {
            throw ticketMissing();
        }
        return ticket;
    }

    private DiningTable findTable(String code) {
        DiningTable table = mapper.table(code);
        if (table == null) {
            throw new BusinessException(404, "TABLE_NOT_FOUND", "找不到这张餐桌");
        }
        return table;
    }

    private IssuedTicket issued(Ticket ticket) {
        return new IssuedTicket(view(ticket), ticket.accessToken());
    }

    private TicketView view(Ticket ticket) {
        int ahead = 0;
        if (ticket.status() == TicketStatus.WAITING) {
            for (Ticket waiting : mapper.waitingTickets(ticket.category())) {
                if (waiting.id().equals(ticket.id())) {
                    break;
                }
                ahead++;
            }
        }
        return view(ticket, ahead);
    }

    private TicketView view(Ticket ticket, int ahead) {
        Needs needs = normalize(ticket.partySize(), TableMatcher.decode(ticket.requiredFeatures()),
                TableMatcher.decode(ticket.preferredFeatures()), ticket.note());
        return new TicketView(ticket.id(), TableMatcher.number(ticket), ticket.businessDate(),
                ticket.category(), ticket.partySize(), Set.of(),
                TableMatcher.decode(needs.preferred()), needs.note(), ticket.status(), ticket.createdAt(),
                ticket.calledAt(), ticket.holdUntil(), ticket.seatedAt(), ticket.departedAt(),
                ticket.tableCode(), ticket.replacedBy(), ahead, currentTableCodes(ticket));
    }

    private Needs validate(TicketInput input) {
        if (input == null || input.partySize() == null || input.partySize() < 1 || input.partySize() > 10) {
            throw new BusinessException(400, "INVALID_PARTY_SIZE", "请输入 1～10 的整数，更大团体请联系迎宾台");
        }
        String note = input.note() == null ? "" : input.note().strip();
        if (note.codePointCount(0, note.length()) > 500) {
            throw new BusinessException(400, "NOTE_TOO_LONG", "备注最多 500 字");
        }
        return normalize(input.partySize(), copyFeatures(input.required()), copyFeatures(input.preferred()), note);
    }

    private Needs normalize(int size, Set<Feature> legacyRequired, Set<Feature> preferred, String note) {
        preferred.addAll(legacyRequired);
        for (Feature facility : List.of(Feature.CHILD_CHAIR, Feature.STROLLER_SPACE)) {
            if (preferred.remove(facility) && !note.contains(facility.label())) {
                String combined = note.isBlank() ? facility.label() : note + "；" + facility.label();
                if (combined.codePointCount(0, combined.length()) <= 500) note = combined;
            }
        }
        return new Needs(size, "", TableMatcher.encode(preferred), note);
    }

    private Set<Feature> copyFeatures(Set<Feature> features) {
        Set<Feature> copy = EnumSet.noneOf(Feature.class);
        if (features != null) {
            for (Feature feature : features) {
                if (feature == null) {
                    throw new BusinessException(400, "INVALID_FEATURE", "用餐需求中包含空值");
                }
                copy.add(feature);
            }
        }
        return copy;
    }

    private String requireTableCode(String code) {
        if (code == null || code.isBlank()) {
            throw new BusinessException(400, "TABLE_REQUIRED", "请先选择餐桌");
        }
        return code.strip().toUpperCase(Locale.ROOT);
    }

    private Instant now() {
        // 和 MySQL DATETIME(6) 保持同一精度，写入后的读回结果与首次响应一致。
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private void requireActiveCall(Ticket ticket, Instant now) {
        if (ticket.status() == TicketStatus.NO_SHOW
                || ticket.status() == TicketStatus.CALLED && !ticket.holdUntil().isAfter(now)) {
            throw conflict("CALL_EXPIRED", "叫号已过期，请重新取号");
        }
        requireStatus(ticket, TicketStatus.CALLED, "该号码当前没有有效的叫号");
    }

    private void requireStatus(Ticket ticket, TicketStatus status, String message) {
        if (ticket.status() != status) {
            throw conflict("INVALID_TICKET_STATUS", message);
        }
    }

    private BusinessException ticketMissing() {
        return new BusinessException(404, "TICKET_NOT_FOUND", "找不到这个号码");
    }

    private BusinessException conflict(String code, String message) {
        return new BusinessException(409, code, message);
    }

    private Command begin(String requestId, Object... arguments) {
        return checkReplay(start(requestId, arguments));
    }

    private Command start(String requestId, Object... arguments) {
        UUID uuid;
        try {
            uuid = UUID.fromString(requestId);
            if (!uuid.toString().equalsIgnoreCase(requestId)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw new BusinessException(400, "INVALID_REQUEST_KEY", "Idempotency-Key 必须是 UUID");
        }

        // 所有写事务先锁同一行，再读取队列和桌况。单店操作在提交前使用同一顺序。
        mapper.lockWrites();
        return new Command(uuid.toString(), fingerprint(arguments), null);
    }

    private Command checkReplay(Command command) {
        CommandResult previous = mapper.command(command.id());
        if (previous != null && !previous.fingerprint().equals(command.fingerprint())) {
            throw conflict("REQUEST_KEY_REUSED", "该请求编号已用于另一项操作");
        }
        return new Command(command.id(), command.fingerprint(), previous);
    }

    private Ticket replayedTicket(Command command) {
        return findTicket(command.previous().ticketId(), null);
    }

    private void save(Command command, String ticketId) {
        mapper.insertCommand(new CommandResult(command.id(), command.fingerprint(), ticketId));
        events.publishEvent(new RestaurantChanged());
    }

    private String fingerprint(Object[] arguments) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            Arrays.stream(arguments).forEach(value -> {
                if (value == null) {
                    digest.update((byte) 0);
                } else {
                    byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
                    digest.update((byte) 1);
                    digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) ':');
                    digest.update(bytes);
                }
            });
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private record Needs(int size, String required, String preferred, String note) {
    }

    private record Command(String id, String fingerprint, CommandResult previous) {
    }
}
