package press.mizhifei.dentist.genai.repository;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import press.mizhifei.dentist.genai.model.Conversation;
import reactor.core.publisher.Flux;

public interface ConversationRepository extends ReactiveMongoRepository<Conversation, String> {
    Flux<Conversation> findBySessionId(String sessionId);
} 