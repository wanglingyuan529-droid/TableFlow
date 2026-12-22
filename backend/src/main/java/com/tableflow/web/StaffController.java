package com.tableflow.web;

import com.tableflow.domain.Restaurant.Board;
import com.tableflow.domain.Restaurant.ChangeInput;
import com.tableflow.domain.Restaurant.DiningTable;
import com.tableflow.domain.Restaurant.IssuedTicket;
import com.tableflow.domain.Restaurant.TableOptions;
import com.tableflow.domain.Restaurant.TicketInput;
import com.tableflow.domain.Restaurant.TicketView;
import com.tableflow.service.BusinessException;
import com.tableflow.service.RestaurantService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/staff")
public class StaffController {

    private final RestaurantService restaurant;

    public StaffController(RestaurantService restaurant) {
        this.restaurant = restaurant;
    }

    @GetMapping("/board")
    public Board board() {
        return restaurant.board();
    }

    @PostMapping("/tickets")
    @ResponseStatus(HttpStatus.CREATED)
    public IssuedTicket issue(
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody TicketInput input) {
        return restaurant.issue(requestId, input);
    }

    @PostMapping("/tickets/direct-seat")
    @ResponseStatus(HttpStatus.CREATED)
    public IssuedTicket directSeat(
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody DirectSeatInput input) {
        if (input.ticket() == null) {
            throw new BusinessException(400, "INVALID_TICKET", "请填写取号人数和用餐需求。");
        }
        return restaurant.directSeat(requestId, input.ticket(), input.tableCode());
    }

    @GetMapping("/tickets/{id}")
    public TicketView ticket(@PathVariable String id) {
        return restaurant.staffTicket(id);
    }

    @GetMapping("/tickets/{id}/tracking")
    public RestaurantService.TrackingCode tracking(@PathVariable String id) {
        return restaurant.trackingCode(id, null);
    }

    @PatchMapping("/tickets/{id}")
    public IssuedTicket changeTicket(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody ChangeInput input) {
        return restaurant.changeTicket(id, null, requestId, input);
    }

    @GetMapping("/tickets/{id}/table-options")
    public TableOptions tableOptions(@PathVariable String id) {
        return restaurant.options(id);
    }

    @PostMapping("/tickets/{id}/call")
    public TicketView call(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody TableSelection input) {
        return restaurant.call(id, input.tableCode(), requestId);
    }

    @PostMapping("/tickets/{id}/recall")
    public TicketView recall(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.recall(id, requestId);
    }

    @PostMapping("/tickets/{id}/merge-call")
    public TicketView mergeAndCall(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody(required = false) MergeSelection input) {
        return restaurant.mergeAndCall(id, requestId, input == null ? null : input.tableCodes());
    }

    @PostMapping("/merge-groups/{id}/split-tables")
    public TicketView splitTables(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody(required = false) MergeSelection input) {
        return restaurant.splitTables(id, requestId, input == null ? null : input.tableCodes());
    }

    @PostMapping("/merge-groups/{id}/split-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void splitAllTables(@PathVariable String id, @RequestHeader("Idempotency-Key") String requestId) {
        restaurant.splitAllTables(id, requestId);
    }

    @PostMapping("/tickets/{id}/move")
    public TicketView move(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody TableSelection input) {
        return restaurant.move(id, input.tableCode(), requestId);
    }

    @PostMapping("/tickets/{id}/seat")
    public TicketView seat(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody(required = false) TableSelection input) {
        return restaurant.seat(id, input == null ? null : input.tableCode(), requestId);
    }

    @PostMapping("/tickets/{id}/cancel")
    public TicketView cancel(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.cancel(id, null, requestId);
    }

    @PostMapping("/tickets/{id}/depart")
    public TicketView depart(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.depart(id, requestId);
    }

    @PostMapping("/tickets/{id}/requeue")
    @ResponseStatus(HttpStatus.CREATED)
    public IssuedTicket requeue(
            @PathVariable String id,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.requeue(id, requestId);
    }

    @PostMapping("/tables/{code}/clean")
    public DiningTable clean(
            @PathVariable String code,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.clean(code, requestId);
    }

    @PostMapping("/tables/{code}/disable")
    public DiningTable disable(
            @PathVariable String code,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.setDisabled(code, true, requestId);
    }

    @PostMapping("/tables/{code}/enable")
    public DiningTable enable(
            @PathVariable String code,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.setDisabled(code, false, requestId);
    }

    record DirectSeatInput(TicketInput ticket, String tableCode) {
    }

    record TableSelection(String tableCode) {
    }

    record MergeSelection(java.util.List<String> tableCodes) {
    }
}
