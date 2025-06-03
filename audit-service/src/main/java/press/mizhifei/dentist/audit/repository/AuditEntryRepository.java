package press.mizhifei.dentist.audit.repository;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;
import press.mizhifei.dentist.audit.model.AuditEntry;

@Repository
public interface AuditEntryRepository extends MongoRepository<AuditEntry, String> {
} 