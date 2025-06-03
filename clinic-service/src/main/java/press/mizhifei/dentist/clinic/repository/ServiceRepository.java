package press.mizhifei.dentist.clinic.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import press.mizhifei.dentist.clinic.model.Service;

import java.util.List;

@Repository
public interface ServiceRepository extends JpaRepository<Service, Integer> {
    
    List<Service> findByClinicIdAndIsActiveTrue(Long clinicId);
    
    List<Service> findByCategoryAndIsActiveTrue(String category);
    
    List<Service> findByClinicIdAndCategoryAndIsActiveTrue(Long clinicId, String category);
    
    List<Service> findByClinicId(Long clinicId);
    
    @Query("SELECT DISTINCT s.category FROM Service s WHERE s.clinicId = :clinicId AND s.category IS NOT NULL")
    List<String> findDistinctCategoriesByClinicId(@Param("clinicId") Long clinicId);
} 