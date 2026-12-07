package press.mizhifei.dentist.userprofile.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import press.mizhifei.dentist.userprofile.model.Patient;

@Repository
public interface PatientRepository extends JpaRepository<Patient, Long> {
} 