package press.mizhifei.dentist.patient.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import press.mizhifei.dentist.patient.model.Patient;

@Repository
public interface PatientRepository extends JpaRepository<Patient, Long> {
} 