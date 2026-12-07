package press.mizhifei.dentist.notification.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationScheduler {
    
    private final NotificationService notificationService;
    
    @Scheduled(fixedDelay = 60000) // Run every minute
    public void processScheduledNotifications() {
        log.debug("Processing scheduled notifications...");
        try {
            notificationService.processScheduledNotifications();
        } catch (Exception e) {
            log.error("Error processing scheduled notifications: {}", e.getMessage());
        }
    }
} 