package com.tableflow.web;

import com.tableflow.domain.Restaurant.ChangeInput;
import com.tableflow.domain.Restaurant.IssuedTicket;
import com.tableflow.domain.Restaurant.Screen;
import com.tableflow.domain.Restaurant.TicketInput;
import com.tableflow.domain.Restaurant.TicketView;
import com.tableflow.service.BusinessException;
import com.tableflow.service.RestaurantService;
import com.tableflow.service.WaitEstimator;
import com.tableflow.service.WaitEstimator.Estimate;
import org.springframework.http.HttpHeaders;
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
@RequestMapping("/api")
public class CustomerController {

    private final RestaurantService restaurant;
    private final WaitEstimator waitEstimator;

    public CustomerController(RestaurantService restaurant, WaitEstimator waitEstimator) {
        this.restaurant = restaurant;
        this.waitEstimator = waitEstimator;
    }

    @GetMapping("/screen")
    public Screen screen() {
        return restaurant.screen();
    }

    @PostMapping("/tickets")
    @ResponseStatus(HttpStatus.CREATED)
    public IssuedTicket issue(
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody TicketInput input) {
        return restaurant.issue(requestId, input);
    }

    @GetMapping("/tickets/{id}")
    public TicketView ticket(
            @PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return restaurant.customerTicket(id, accessToken(authorization));
    }

    @GetMapping("/tickets/{id}/replacement")
    public IssuedTicket replacement(
            @PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return restaurant.customerReplacement(id, accessToken(authorization));
    }

    @GetMapping("/tickets/{id}/tracking")
    public RestaurantService.TrackingCode tracking(@PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return restaurant.trackingCode(id, accessToken(authorization));
    }

    @GetMapping("/progress/{id}")
    public RestaurantService.TicketProgress progress(@PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return restaurant.trackingProgress(id, accessToken(authorization));
    }

    @GetMapping("/tickets/{id}/estimate")
    public Estimate estimate(
            @PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return waitEstimator.estimate(id, accessToken(authorization));
    }

    @PatchMapping("/tickets/{id}")
    public IssuedTicket changeTicket(
            @PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader("Idempotency-Key") String requestId,
            @RequestBody ChangeInput input) {
        return restaurant.changeTicket(id, accessToken(authorization), requestId, input);
    }

    @PostMapping("/tickets/{id}/cancel")
    public TicketView cancel(
            @PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader("Idempotency-Key") String requestId) {
        return restaurant.cancel(id, accessToken(authorization), requestId);
    }

    private String accessToken(String authorization) {
        String prefix = "Bearer ";
        if (authorization != null && authorization.regionMatches(true, 0, prefix, 0, prefix.length())) {
            String token = authorization.substring(prefix.length()).strip();
            if (!token.isEmpty()) {
                return token;
            }
        }
        throw new BusinessException(404, "TICKET_NOT_FOUND", "未找到该号码。");
    }
}
