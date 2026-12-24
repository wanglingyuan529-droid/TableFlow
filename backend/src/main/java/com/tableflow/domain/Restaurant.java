package com.tableflow.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Restaurant {

    private Restaurant() {
    }

    public enum Category {
        A, B, C, D;

        public static Category forPartySize(int size) {
            if (size <= 2) {
                return A;
            }
            if (size <= 4) {
                return B;
            }
            if (size <= 6) {
                return C;
            }
            return D;
        }
    }

    public enum TableStatus {
        AVAILABLE, RESERVED, OCCUPIED, CLEANING, DISABLED
    }

    public enum TicketStatus {
        WAITING, CALLED, DINING, COMPLETED, CANCELLED, NO_SHOW
    }

    public enum Feature {
        WINDOW("靠窗"),
        QUIET("安静"),
        NEAR_ENTRANCE("靠近入口"),
        AWAY_FROM_ENTRANCE("远离入口"),
        CHILD_CHAIR("可放儿童椅"),
        STROLLER_SPACE("有婴儿车空间");

        private final String label;

        Feature(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public boolean facility() {
            return this == CHILD_CHAIR || this == STROLLER_SPACE;
        }

        public boolean matches(DiningTable table) {
            return switch (this) {
                case WINDOW -> table.windowSide();
                case QUIET -> table.quiet();
                case NEAR_ENTRANCE -> table.nearEntrance();
                case AWAY_FROM_ENTRANCE -> !table.nearEntrance();
                case CHILD_CHAIR -> table.childChair();
                case STROLLER_SPACE -> table.strollerSpace();
            };
        }
    }

    public record DiningTable(
            String code, Category category, int capacity, String area, int x, int y,
            boolean windowSide, boolean quiet, boolean nearEntrance, boolean childChair,
            boolean strollerSpace, TableStatus status) {
    }

    public record Ticket(
            String id, LocalDate businessDate, Category category, int number, int partySize,
            String requiredFeatures, String preferredFeatures, String note, String accessToken,
            TicketStatus status, Instant createdAt, Instant calledAt, Instant holdUntil,
            Instant seatedAt, Instant departedAt, String tableCode, String replacedBy, boolean simulated) {

        public Ticket withNeeds(int size, String required, String preferred, String newNote) {
            return new Ticket(id, businessDate, category, number, size, required, preferred, newNote,
                    accessToken, status, createdAt, calledAt, holdUntil, seatedAt, departedAt, tableCode, replacedBy,
                    simulated);
        }

        public Ticket called(String code, Instant now, Instant deadline) {
            return new Ticket(id, businessDate, category, number, partySize, requiredFeatures,
                    preferredFeatures, note, accessToken, TicketStatus.CALLED, createdAt, now,
                    deadline, seatedAt, departedAt, code, replacedBy, simulated);
        }

        public Ticket seated(String code, Instant now) {
            return new Ticket(id, businessDate, category, number, partySize, requiredFeatures,
                    preferredFeatures, note, accessToken, TicketStatus.DINING, createdAt, calledAt,
                    holdUntil, now, departedAt, code, replacedBy, simulated);
        }

        public Ticket ended(TicketStatus newStatus, Instant left, String replacement) {
            return new Ticket(id, businessDate, category, number, partySize, requiredFeatures,
                    preferredFeatures, note, accessToken, newStatus, createdAt, calledAt, holdUntil,
                    seatedAt, left, tableCode, replacement, simulated);
        }
    }

    public record CommandResult(String requestId, String fingerprint, String ticketId) {
    }

    public record TicketInput(Integer partySize, Set<Feature> required, Set<Feature> preferred, String note) {
    }

    public record ChangeInput(Integer partySize, Set<Feature> required, Set<Feature> preferred,
                              String note, Boolean confirmCategoryChange) {
        public ChangeInput {
            confirmCategoryChange = Boolean.TRUE.equals(confirmCategoryChange);
        }
    }

    public record TicketView(
            String id, String number, LocalDate businessDate, Category category, int partySize,
            Set<Feature> required, Set<Feature> preferred, String note, TicketStatus status,
            Instant createdAt, Instant calledAt, Instant holdUntil, Instant seatedAt,
            Instant departedAt, String tableCode, String replacedBy, int aheadCount,
            List<String> tableCodes) {
    }

    public record IssuedTicket(TicketView ticket, String accessToken) {
    }

    public record Board(List<DiningTable> tables, List<TicketView> tickets, Instant serverTime,
                        List<TicketView> recentNoShows, List<LinkedTables> linkedTables, List<MergeGroup> mergeGroups) {
        public Board(List<DiningTable> tables, List<TicketView> tickets, Instant serverTime) {
            this(tables, tickets, serverTime, List.of(), List.of(), List.of());
        }
    }

    public record CallView(String number, LocalDate businessDate, String tableCode,
                           Instant calledAt, Instant holdUntil, List<String> tableCodes, long callId) {
    }

    public record Screen(List<CallView> calls, Map<Category, Long> waitingCounts, Instant serverTime) {
    }

    public record TableOption(DiningTable table, boolean eligible, List<String> reasons,
                              String firstEligibleNumber, LocalDate firstEligibleDate,
                              List<Feature> matchedPreferences, List<Feature> unmetPreferences) {
    }

    public record LinkedTables(String first, String second) {
    }

    public record MergedTable(String groupId, String ticketId, String code, TableStatus status) {
    }

    public record MergeGroup(String id, String ticketId, TableStatus status, List<String> tableCodes) {
    }

    public record TableOptions(List<TableOption> recommended, List<TableOption> tables) {
    }
}
