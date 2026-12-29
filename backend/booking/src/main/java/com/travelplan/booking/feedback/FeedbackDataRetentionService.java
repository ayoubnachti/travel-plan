package com.travelplan.booking.feedback;

import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class FeedbackDataRetentionService {
    private final FeedbackRepository feedback;
    private final ReportsRepository reports;

    FeedbackDataRetentionService(FeedbackRepository feedback, ReportsRepository reports) {
        this.feedback = feedback;
        this.reports = reports;
    }

    public void anonymizeUser(UUID userId) {
        feedback.anonymizeUser(userId);
        reports.anonymizeUser(userId);
    }
}
