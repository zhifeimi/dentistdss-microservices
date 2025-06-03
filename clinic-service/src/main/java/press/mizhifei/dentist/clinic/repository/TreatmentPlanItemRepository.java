package press.mizhifei.dentist.clinic.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import press.mizhifei.dentist.clinic.model.TreatmentPlanItem;

import java.util.List;

@Repository
public interface TreatmentPlanItemRepository extends JpaRepository<TreatmentPlanItem, Integer> {
    
    List<TreatmentPlanItem> findByTreatmentPlanIdOrderBySequenceOrder(Integer treatmentPlanId);
    
    List<TreatmentPlanItem> findByTreatmentPlanIdAndStatus(Integer treatmentPlanId, String status);
} 