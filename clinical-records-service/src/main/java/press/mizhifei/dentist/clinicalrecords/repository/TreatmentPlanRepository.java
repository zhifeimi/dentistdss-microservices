package press.mizhifei.dentist.clinicalrecords.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import press.mizhifei.dentist.clinicalrecords.model.TreatmentPlan;

import java.util.List;

@Repository
public interface TreatmentPlanRepository extends JpaRepository<TreatmentPlan, Integer> {
    
    List<TreatmentPlan> findByPatientIdOrderByCreatedAtDesc(Long patientId);
    
    List<TreatmentPlan> findByDentistIdOrderByCreatedAtDesc(Long dentistId);
    
    List<TreatmentPlan> findByPatientIdAndStatus(Long patientId, String status);
    
    List<TreatmentPlan> findByClinicIdAndStatus(Long clinicId, String status);
    
    @Query("SELECT tp FROM TreatmentPlan tp WHERE tp.parentPlanId = :parentPlanId " +
           "ORDER BY tp.version DESC")
    List<TreatmentPlan> findPlanVersions(@Param("parentPlanId") Integer parentPlanId);
    
    @Query("SELECT tp FROM TreatmentPlan tp WHERE tp.patientId = :patientId " +
           "AND tp.parentPlanId IS NULL ORDER BY tp.createdAt DESC")
    List<TreatmentPlan> findOriginalPlansByPatient(@Param("patientId") Long patientId);
}
