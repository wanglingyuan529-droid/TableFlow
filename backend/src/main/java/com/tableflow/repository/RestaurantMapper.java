package com.tableflow.repository;

import com.tableflow.domain.Restaurant.Category;
import com.tableflow.domain.Restaurant.CommandResult;
import com.tableflow.domain.Restaurant.DiningTable;
import com.tableflow.domain.Restaurant.MergedTable;
import com.tableflow.domain.Restaurant.TableStatus;
import com.tableflow.domain.Restaurant.Ticket;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface RestaurantMapper {

    @Insert("INSERT INTO ticket_calls (ticket_id) VALUES (#{ticketId})")
    void recordCall(@Param("ticketId") String ticketId);

    @Select("SELECT COALESCE(MAX(id), 0) FROM ticket_calls WHERE ticket_id = #{ticketId}")
    long lastCallId(@Param("ticketId") String ticketId);

    String TABLE_COLUMNS = """
            code, category, capacity, area, x, y, window_side AS windowSide, quiet,
            near_entrance AS nearEntrance, child_chair AS childChair, stroller_space AS strollerSpace, status
            """;

    String TICKET_COLUMNS = """
            id, business_date AS businessDate, category, ticket_number AS number, party_size AS partySize,
            required_features AS requiredFeatures, preferred_features AS preferredFeatures, note,
            access_token AS accessToken, status, created_at AS createdAt, called_at AS calledAt,
            hold_until AS holdUntil, seated_at AS seatedAt, departed_at AS departedAt,
            table_code AS tableCode, replaced_by AS replacedBy, simulated
            """;

    String QUEUE_ORDER = "ORDER BY created_at, business_date, ticket_number, id";

    // Each write transaction acquires this row before reading the current queue or table status.
    @Select("SELECT id FROM restaurant_write_lock WHERE id = 1 FOR UPDATE")
    int lockWrites();

    @Select("SELECT " + TABLE_COLUMNS + "FROM dining_tables ORDER BY code")
    List<DiningTable> tables();

    @Select("SELECT " + TABLE_COLUMNS + "FROM dining_tables WHERE code = #{code}")
    DiningTable table(@Param("code") String code);

    @Select("SELECT " + TICKET_COLUMNS + "FROM tickets WHERE id = #{id}")
    Ticket ticket(@Param("id") String id);

    @Select("SELECT " + TICKET_COLUMNS
            + "FROM tickets WHERE status IN ('WAITING', 'CALLED', 'DINING') " + QUEUE_ORDER)
    List<Ticket> activeTickets();

    @Select("SELECT " + TICKET_COLUMNS + """
            FROM tickets
            WHERE status = 'NO_SHOW' AND replaced_by IS NULL AND hold_until >= #{since}
            ORDER BY hold_until DESC, id LIMIT 20
            """)
    List<Ticket> recentNoShows(@Param("since") Instant since);

    @Select("SELECT " + TICKET_COLUMNS
            + "FROM tickets WHERE status = 'WAITING' AND category = #{category} " + QUEUE_ORDER)
    List<Ticket> waitingTickets(@Param("category") Category category);

    @Select("SELECT " + TICKET_COLUMNS
            + "FROM tickets WHERE status = 'CALLED' AND hold_until <= #{now} ORDER BY hold_until, id")
    List<Ticket> expiredCalls(@Param("now") Instant now);

    @Select("""
            SELECT ticket_number FROM ticket_sequences
            WHERE business_date = #{businessDate} AND category = #{category}
            """)
    Integer sequence(@Param("businessDate") LocalDate businessDate, @Param("category") Category category);

    @Insert("""
            INSERT INTO ticket_sequences (business_date, category, ticket_number)
            VALUES (#{businessDate}, #{category}, #{number})
            ON DUPLICATE KEY UPDATE ticket_number = #{number}
            """)
    void setSequence(@Param("businessDate") LocalDate businessDate,
                     @Param("category") Category category, @Param("number") int number);

    @Insert("""
            INSERT INTO tickets (
                id, business_date, category, ticket_number, party_size,
                required_features, preferred_features, note, access_token, status,
                created_at, called_at, hold_until, seated_at, departed_at, table_code, replaced_by, simulated
            ) VALUES (
                #{id}, #{businessDate}, #{category}, #{number}, #{partySize},
                #{requiredFeatures}, #{preferredFeatures}, #{note}, #{accessToken}, #{status},
                #{createdAt}, #{calledAt}, #{holdUntil}, #{seatedAt}, #{departedAt}, #{tableCode}, #{replacedBy},
                #{simulated}
            )
            """)
    void insertTicket(Ticket ticket);

    @Update("""
            UPDATE tickets
            SET party_size = #{partySize}, required_features = #{requiredFeatures},
                preferred_features = #{preferredFeatures}, note = #{note}, status = #{status},
                called_at = #{calledAt}, hold_until = #{holdUntil}, seated_at = #{seatedAt},
                departed_at = #{departedAt}, table_code = #{tableCode}, replaced_by = #{replacedBy}
            WHERE id = #{id}
            """)
    void updateTicket(Ticket ticket);

    @Update("UPDATE dining_tables SET status = #{status} WHERE code = #{code}")
    void updateTableStatus(@Param("code") String code, @Param("status") TableStatus status);

    @Insert("""
            INSERT INTO allocations (ticket_id, table_code, assigned_at, seated_at)
            VALUES (#{ticketId}, #{tableCode}, #{assignedAt}, #{seatedAt})
            """)
    void insertAllocation(@Param("ticketId") String ticketId, @Param("tableCode") String tableCode,
                          @Param("assignedAt") Instant assignedAt, @Param("seatedAt") Instant seatedAt);

    @Insert("""
            <script>
            INSERT INTO allocations (ticket_id, table_code, assigned_at, merge_group, table_slot)
            VALUES
            <foreach collection="codes" item="code" index="slot" separator=",">
                (#{ticketId}, #{code}, #{assignedAt}, #{group}, #{slot} + 1)
            </foreach>
            </script>
            """)
    void insertMergedAllocation(@Param("ticketId") String ticketId,
                                @Param("codes") List<String> codes,
                                @Param("assignedAt") Instant assignedAt, @Param("group") String group);

    @Select("SELECT table_code FROM allocations WHERE active_ticket_id = #{ticketId} ORDER BY table_slot")
    List<String> activeTableCodes(@Param("ticketId") String ticketId);

    String OPEN_MERGE_MEMBERS = """
            SELECT a.merge_group AS groupId, a.ticket_id AS ticketId, a.table_code AS code, d.status
            FROM allocations a JOIN dining_tables d ON d.code = a.table_code
            WHERE a.merge_group IS NOT NULL AND a.cleaned_at IS NULL
              AND (a.ended_at IS NULL OR a.seated_at IS NOT NULL)
            """;

    @Select(OPEN_MERGE_MEMBERS + "ORDER BY a.merge_group, a.table_slot")
    List<MergedTable> mergedTables();

    @Select(OPEN_MERGE_MEMBERS + "AND a.merge_group = #{groupId} ORDER BY a.table_slot")
    List<MergedTable> mergeMembers(@Param("groupId") String groupId);

    @Update("""
            <script>
            UPDATE allocations
            SET ended_at = COALESCE(ended_at, #{cleanedAt}), cleaned_at = #{cleanedAt}
            WHERE merge_group = #{groupId} AND seated_at IS NOT NULL AND cleaned_at IS NULL
              AND table_code IN
              <foreach collection="codes" item="code" open="(" separator="," close=")">#{code}</foreach>
            </script>
            """)
    int releaseMergedTables(@Param("groupId") String groupId, @Param("codes") List<String> codes,
                            @Param("cleanedAt") Instant cleanedAt);

    @Update("""
            UPDATE allocations SET merge_group = NULL, table_slot = 1
            WHERE merge_group = #{groupId} AND table_code = #{code} AND ended_at IS NULL
            """)
    int unmergeRemainingTable(@Param("groupId") String groupId, @Param("code") String code);

    @Select("""
            SELECT table_code FROM allocations
            WHERE merge_group = (
                SELECT merge_group FROM allocations
                WHERE table_code = #{tableCode} AND seated_at IS NOT NULL
                  AND ended_at IS NOT NULL AND cleaned_at IS NULL
                ORDER BY ended_at DESC, id DESC LIMIT 1
            )
              AND ended_at IS NOT NULL AND cleaned_at IS NULL
            ORDER BY table_slot
            """)
    List<String> linkedTablesToClean(@Param("tableCode") String tableCode);

    @Update("UPDATE allocations SET seated_at = #{seatedAt} WHERE active_ticket_id = #{ticketId}")
    void seatAllocation(@Param("ticketId") String ticketId, @Param("seatedAt") Instant seatedAt);

    @Update("UPDATE allocations SET ended_at = #{endedAt} WHERE active_ticket_id = #{ticketId}")
    void closeAllocation(@Param("ticketId") String ticketId, @Param("endedAt") Instant endedAt);

    @Update("""
            UPDATE allocations
            SET cleaned_at = #{cleanedAt}
            WHERE table_code = #{tableCode}
                AND seated_at IS NOT NULL AND ended_at IS NOT NULL AND cleaned_at IS NULL
            ORDER BY ended_at DESC, id DESC
            LIMIT 1
            """)
    void recordCleanup(@Param("tableCode") String tableCode, @Param("cleanedAt") Instant cleanedAt);

    @Select("""
            SELECT request_id AS requestId, fingerprint, ticket_id AS ticketId
            FROM command_results WHERE request_id = #{requestId}
            """)
    CommandResult command(@Param("requestId") String requestId);

    @Insert("""
            INSERT INTO command_results (request_id, fingerprint, ticket_id)
            VALUES (#{requestId}, #{fingerprint}, #{ticketId})
            """)
    void insertCommand(CommandResult command);
}
