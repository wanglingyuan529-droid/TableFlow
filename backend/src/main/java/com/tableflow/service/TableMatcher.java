package com.tableflow.service;

import com.tableflow.domain.Restaurant.DiningTable;
import com.tableflow.domain.Restaurant.Feature;
import com.tableflow.domain.Restaurant.TableOption;
import com.tableflow.domain.Restaurant.TableOptions;
import com.tableflow.domain.Restaurant.TableStatus;
import com.tableflow.domain.Restaurant.Ticket;
import com.tableflow.domain.Restaurant.TicketStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

final class TableMatcher {

    private static final Comparator<Ticket> ARRIVAL_ORDER = Comparator.comparing(Ticket::createdAt)
            .thenComparing(Ticket::businessDate).thenComparingInt(Ticket::number).thenComparing(Ticket::id);

    private TableMatcher() {
    }

    static String encode(Set<Feature> features) {
        return features.stream().sorted().map(Feature::name).collect(Collectors.joining(","));
    }

    static Set<Feature> decode(String encoded) {
        Set<Feature> features = EnumSet.noneOf(Feature.class);
        if (!encoded.isEmpty()) {
            Arrays.stream(encoded.split(",")).map(Feature::valueOf).forEach(features::add);
        }
        return features;
    }

    static String number(Ticket ticket) {
        return String.format(Locale.ROOT, "%s%03d", ticket.category(), ticket.number());
    }

    static TableOptions options(Ticket ticket, List<DiningTable> tables, List<Ticket> waiting) {
        List<TableOption> assessments = tables.stream()
                .map(table -> assess(ticket, table, waiting)).toList();
        return orderedOptions(ticket, assessments);
    }

    static TableOptions moveOptions(Ticket ticket, List<DiningTable> tables, List<Ticket> waiting) {
        List<TableOption> assessments = tables.stream()
                .map(table -> assessMove(ticket, table, waiting)).toList();
        return orderedOptions(ticket, assessments);
    }

    private static TableOptions orderedOptions(Ticket ticket, List<TableOption> assessments) {
        List<TableOption> recommended = assessments.stream().filter(TableOption::eligible)
                .sorted(Comparator.<TableOption>comparingInt(option -> option.matchedPreferences().size()).reversed()
                        .thenComparingInt(option -> option.table().capacity() - ticket.partySize())
                        .thenComparing(option -> option.table().code()))
                .limit(3)
                .toList();
        return new TableOptions(recommended, assessments);
    }

    static TableOption assess(Ticket ticket, DiningTable table, List<Ticket> waiting) {
        return assess(ticket, table, waiting, false);
    }

    static TableOption assessMove(Ticket ticket, DiningTable table, List<Ticket> waiting) {
        return assess(ticket, table, waiting, true);
    }

    private static TableOption assess(Ticket ticket, DiningTable table, List<Ticket> waiting, boolean move) {
        List<String> reasons = new ArrayList<>();
        if (ticket.status() != (move ? TicketStatus.DINING : TicketStatus.WAITING)) {
            reasons.add("该号码当前无法选桌");
        }
        if (table.status() != TableStatus.AVAILABLE) {
            reasons.add(switch (table.status()) {
                case RESERVED -> "餐桌已保留";
                case OCCUPIED -> "餐桌正在使用";
                case CLEANING -> "餐桌等待清台";
                case DISABLED -> "餐桌暂停使用";
                case AVAILABLE -> throw new IllegalStateException();
            });
        }
        if (table.capacity() < ticket.partySize()) {
            reasons.add("容纳人数不足");
        } else if (table.category() != ticket.category()) {
            reasons.add("餐桌与取号类别不匹配");
        }
        Ticket first = null;
        if (reasons.isEmpty()) {
            first = waiting.stream().filter(candidate -> compatible(candidate, table))
                    .filter(candidate -> !move || arrivedEarlier(candidate, ticket)).findFirst().orElse(null);
            if (first != null && !first.id().equals(ticket.id())) {
                reasons.add("请先服务 " + number(first) + " 号");
            }
        }
        boolean blockedByQueue = first != null && !first.id().equals(ticket.id());
        Set<Feature> preferences = decode(ticket.preferredFeatures());
        preferences.addAll(decode(ticket.requiredFeatures()));
        preferences.removeIf(Feature::facility);
        return new TableOption(table, reasons.isEmpty(), List.copyOf(reasons),
                blockedByQueue ? number(first) : null, blockedByQueue ? first.businessDate() : null,
                preferences.stream().filter(feature -> feature.matches(table)).toList(),
                preferences.stream().filter(feature -> !feature.matches(table)).toList());
    }

    static Optional<Ticket> earlierForMerge(Ticket ticket, List<DiningTable> tables, List<Ticket> active) {
        int capacity = tables.stream().mapToInt(DiningTable::capacity).sum();
        return active.stream().filter(candidate -> candidate.status() == TicketStatus.WAITING)
                .filter(candidate -> arrivedEarlier(candidate, ticket))
                .filter(candidate -> (candidate.category() == ticket.category() && candidate.partySize() <= capacity)
                        || tables.stream().anyMatch(table -> compatible(candidate, table)))
                .findFirst();
    }

    private static boolean arrivedEarlier(Ticket candidate, Ticket ticket) {
        if (candidate.category() != ticket.category()) {
            // 同一微秒的跨类别号码不可用各类别的序号比较，保守地优先原队列。
            return !candidate.createdAt().isAfter(ticket.createdAt());
        }
        return ARRIVAL_ORDER.compare(candidate, ticket) < 0;
    }

    private static boolean compatible(Ticket ticket, DiningTable table) {
        return table.category() == ticket.category() && table.capacity() >= ticket.partySize();
    }
}
