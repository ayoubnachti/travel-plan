package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.FeedbackModels.CreateFeedback;
import static com.travelplan.booking.feedback.FeedbackModels.Feedback;
import static com.travelplan.booking.feedback.FeedbackModels.FeedbackView;
import static com.travelplan.booking.feedback.FeedbackModels.Page;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FeedbackController {
    private final FeedbackService service;

    FeedbackController(FeedbackService service) {
        this.service = service;
    }

    record FeedbackRequest(@NotNull UUID travelId, @Min(1) @Max(5) int rating, @Size(max = 2000) String comment) {
    }

    @PostMapping("/api/feedback")
    @ResponseStatus(HttpStatus.CREATED)
    Feedback create(@AuthenticationPrincipal Jwt token, @Valid @RequestBody FeedbackRequest request) {
        return service.create(UUID.fromString(token.getSubject()),
                new CreateFeedback(request.travelId(), request.rating(), request.comment()));
    }

    @GetMapping("/api/feedback")
    Page<FeedbackView> list(@AuthenticationPrincipal Jwt token, @RequestParam(required = false) UUID travelId,
            @RequestParam(required = false) UUID managerId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.list(token.getClaimAsString("role"), travelId, managerId, page, size);
    }
}
