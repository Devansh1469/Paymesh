package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.rules.RoutingRuleRepository;
import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RuleCriteria;
import com.paymesh.payment.domain.rules.RuleEffect;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcRoutingRuleRepository implements RoutingRuleRepository {

    private static final String COLUMNS = """
            id, name, effect, provider, priority, enabled, merchant_id, method,
            min_amount_paise, max_amount_paise, created_at, updated_at
            """;

    private final JdbcClient jdbc;

    JdbcRoutingRuleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Rule rule) {
        RuleCriteria criteria = rule.criteria();
        jdbc.sql("""
                        INSERT INTO routing_rules (id, name, effect, provider, priority, enabled, merchant_id,
                                                   method, min_amount_paise, max_amount_paise, created_at, updated_at)
                        VALUES (:id, :name, :effect, :provider, :priority, :enabled, :merchantId,
                                :method, :min, :max, :createdAt, :updatedAt)
                        """)
                .param("id", rule.id())
                .param("name", rule.name())
                .param("effect", rule.effect().name())
                .param("provider", rule.provider())
                .param("priority", rule.priority())
                .param("enabled", rule.enabled())
                .param("merchantId", criteria.merchantId())
                .param("method", criteria.method() == null ? null : criteria.method().name())
                .param("min", criteria.minAmountPaise())
                .param("max", criteria.maxAmountPaise())
                .param("createdAt", Timestamps.toDb(rule.createdAt()))
                .param("updatedAt", Timestamps.toDb(rule.updatedAt()))
                .update();
    }

    @Override
    public List<Rule> findAll() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM routing_rules ORDER BY created_at, id")
                .query(JdbcRoutingRuleRepository::map)
                .list();
    }

    @Override
    public List<Rule> findActive() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM routing_rules WHERE enabled ORDER BY created_at, id")
                .query(JdbcRoutingRuleRepository::map)
                .list();
    }

    @Override
    public Optional<Rule> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM routing_rules WHERE id = :id")
                .param("id", id)
                .query(JdbcRoutingRuleRepository::map)
                .optional();
    }

    @Override
    public boolean setEnabled(UUID id, boolean enabled, Instant now) {
        return jdbc.sql("UPDATE routing_rules SET enabled = :enabled, updated_at = :now WHERE id = :id")
                .param("enabled", enabled)
                .param("now", Timestamps.toDb(now))
                .param("id", id)
                .update() == 1;
    }

    private static Rule map(ResultSet rs, int rowNum) throws SQLException {
        String method = rs.getString("method");
        // Goes through the constructors, so a corrupt row fails loudly instead of loading.
        RuleCriteria criteria = new RuleCriteria(
                rs.getString("merchant_id"),
                method == null ? null : PaymentMethod.valueOf(method),
                rs.getObject("min_amount_paise", Long.class),
                rs.getObject("max_amount_paise", Long.class));
        return new Rule(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                RuleEffect.valueOf(rs.getString("effect")),
                rs.getString("provider"),
                rs.getInt("priority"),
                rs.getBoolean("enabled"),
                criteria,
                Timestamps.fromDb(rs, "created_at"),
                Timestamps.fromDb(rs, "updated_at"));
    }
}