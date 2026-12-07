package press.mizhifei.dentist.notification.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import press.mizhifei.dentist.notification.model.NotificationTemplate;
import press.mizhifei.dentist.notification.model.NotificationType;

import java.util.Optional;

@Repository
public interface NotificationTemplateRepository extends JpaRepository<NotificationTemplate, Integer> {
    
    Optional<NotificationTemplate> findByNameAndIsActiveTrue(String name);
    
    Optional<NotificationTemplate> findByNameAndTypeAndIsActiveTrue(String name, NotificationType type);
} 