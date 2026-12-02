package com.example.quant.agent.platform;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class AgentEntryDirectionPersistenceTest {
    @Autowired TradingAgentRepository agents;
    @Autowired TestEntityManager em;

    @Test void agentsOfTheSameOwnerRetainIndependentDirections() {
        var first = agent("first");
        first.setEntryDirection(AgentEntryDirection.REVERSE);
        var second = agent("second");
        agents.saveAndFlush(first);
        agents.saveAndFlush(second);
        em.clear();
        assertThat(agents.findById(first.getId()).orElseThrow().getEntryDirection()).isEqualTo(AgentEntryDirection.REVERSE);
        assertThat(agents.findById(second.getId()).orElseThrow().getEntryDirection()).isEqualTo(AgentEntryDirection.FOLLOW);
    }

    private TradingAgentEntity agent(String name) {
        var agent = new TradingAgentEntity();
        agent.setName(name);
        agent.setUserName("same-owner");
        agent.setCreatedAt(Instant.now());
        agent.setUpdatedAt(Instant.now());
        return agent;
    }
}
