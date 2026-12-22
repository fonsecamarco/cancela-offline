package br.com.marcofonseca.cancelaoffline.sincronizacao;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import br.com.marcofonseca.cancelaoffline.CancelaOfflineAplicacao;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
class SincronizacaoMovimentosTest {
    @Container
    static final PostgreSQLContainer LOCAL = new PostgreSQLContainer("postgres:17");

    @Container
    static final PostgreSQLContainer CENTRAL = new PostgreSQLContainer("postgres:17");

    private static final UUID TICKET_LEGADO = UUID.fromString("30000000-0000-0000-0000-000000000003");
    private static final UUID ENTRADA_LEGADA = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID SAIDA_LEGADA = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final OffsetDateTime HORARIO_LEGADO = OffsetDateTime.parse("2020-01-01T10:00:00Z");

    @Test
    void atendeSemCentralERetomaEmOrdemAposFalhaNaConfirmacaoLocal() throws Exception {
        var conexaoLocal = conexao(LOCAL);
        var local = JdbcClient.create(conexaoLocal);
        var central = JdbcClient.create(conexao(CENTRAL));
        Flyway.configure().dataSource(conexaoLocal).target("2").load().migrate();
        new TransactionTemplate(new JdbcTransactionManager(conexaoLocal))
                .executeWithoutResult(status -> gravarTicketLegado(local));

        // Congela o servidor sem trocar o endereço configurado na aplicação.
        var docker = CENTRAL.getDockerClient();
        String container = CENTRAL.getContainerId();
        docker.pauseContainerCmd(container).exec();
        try (var aplicacao = SpringApplication.run(CancelaOfflineAplicacao.class,
                "--server.port=0",
                "--spring.datasource.url=" + LOCAL.getJdbcUrl(),
                "--spring.datasource.username=" + LOCAL.getUsername(),
                "--spring.datasource.password=" + LOCAL.getPassword(),
                "--cancela.central.url=" + CENTRAL.getJdbcUrl(),
                "--cancela.central.usuario=" + CENTRAL.getUsername(),
                "--cancela.central.senha=" + CENTRAL.getPassword(),
                "--cancela.sincronizacao.intervalo=200ms");
                HttpClient http = HttpClient.newHttpClient()) {
            int porta = ((WebServerApplicationContext) aplicacao).getWebServer().getPort();
            UUID ticketNovo = emitirERegistrarSaida(http, porta, aplicacao.getBean(JsonMapper.class));
            assertThat(pendentes(local, TICKET_LEGADO)).isEqualTo(2);
            assertThat(pendentes(local, ticketNovo)).isEqualTo(2);

            impedirConfirmacaoDaEntradaLegada(local);
            docker.unpauseContainerCmd(container).exec();

            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                assertThat(central.sql("SELECT to_regclass('public.movimento') IS NOT NULL")
                        .query(Boolean.class).single()).isTrue();
                assertThat(eventos(central, TICKET_LEGADO)).containsExactly(ENTRADA_LEGADA);
                assertThat(local.sql("SELECT is_called FROM tentativas_confirmacao")
                        .query(Boolean.class).single()).isTrue();
            });

            // O central já confirmou a entrada e a saída espera pela confirmação local.
            assertThat(pendentes(local, TICKET_LEGADO)).isEqualTo(2);
            long ordemOriginal = central.sql("SELECT ordem FROM movimento WHERE evento_id = :id")
                    .param("id", ENTRADA_LEGADA).query(Long.class).single();

            local.sql("DROP TRIGGER falha_confirmacao ON outbox").update();

            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                assertThat(pendentes(local, TICKET_LEGADO)).isZero();
                assertThat(pendentes(local, ticketNovo)).isZero();
            });
            assertThat(eventos(central, TICKET_LEGADO)).containsExactly(ENTRADA_LEGADA, SAIDA_LEGADA);
            assertThat(central.sql("SELECT ordem FROM movimento WHERE evento_id = :id")
                    .param("id", ENTRADA_LEGADA).query(Long.class).single()).isEqualTo(ordemOriginal);
            assertThat(central.sql("""
                    SELECT ocorrido_em FROM movimento WHERE ticket_id = :id ORDER BY ordem
                    """)
                    .param("id", TICKET_LEGADO).query(OffsetDateTime.class).list())
                    .containsExactly(HORARIO_LEGADO, HORARIO_LEGADO);

            var eventosNovos = local.sql("""
                    SELECT id FROM outbox WHERE ticket_id = :id
                    ORDER BY CASE tipo WHEN 'ENTRADA_REGISTRADA' THEN 0 ELSE 1 END
                    """)
                    .param("id", ticketNovo).query(UUID.class).list();
            assertThat(eventosNovos).hasSize(2);
            assertThat(eventos(central, ticketNovo)).containsExactlyElementsOf(eventosNovos);
            assertThat(central.sql("""
                    SELECT tipo FROM movimento WHERE ticket_id = :id ORDER BY ordem
                    """)
                    .param("id", ticketNovo).query(String.class).list())
                    .containsExactly("ENTRADA_REGISTRADA", "SAIDA_REGISTRADA");
        } finally {
            if (Boolean.TRUE.equals(docker.inspectContainerCmd(container).exec().getState().getPaused())) {
                docker.unpauseContainerCmd(container).exec();
            }
        }
    }

    private void gravarTicketLegado(JdbcClient local) {
        local.sql("""
                INSERT INTO ticket (id, pista, entrada_em, saida_em)
                VALUES (:id, 'entrada-legada', :horario, :horario)
                """)
                .param("id", TICKET_LEGADO).param("horario", HORARIO_LEGADO).update();
        local.sql("""
                INSERT INTO outbox (id, ticket_id, tipo)
                VALUES (:saida, :ticket, 'SAIDA_REGISTRADA'), (:entrada, :ticket, 'ENTRADA_REGISTRADA')
                """)
                .param("saida", SAIDA_LEGADA)
                .param("entrada", ENTRADA_LEGADA)
                .param("ticket", TICKET_LEGADO)
                .update();
    }

    private void impedirConfirmacaoDaEntradaLegada(JdbcClient local) {
        // A sequência registra a tentativa mesmo quando a transação reverte.
        local.sql("CREATE SEQUENCE tentativas_confirmacao").update();
        local.sql("""
                CREATE FUNCTION recusar_confirmacao() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    PERFORM nextval('tentativas_confirmacao');
                    RAISE EXCEPTION 'Falha de confirmação local simulada';
                END
                $$
                """).update();
        local.sql("""
                CREATE TRIGGER falha_confirmacao BEFORE UPDATE OF enviado_em ON outbox
                FOR EACH ROW WHEN (NEW.id = '%s') EXECUTE FUNCTION recusar_confirmacao()
                """.formatted(ENTRADA_LEGADA)).update();
    }

    private DriverManagerDataSource conexao(PostgreSQLContainer banco) {
        return new DriverManagerDataSource(banco.getJdbcUrl(), banco.getUsername(), banco.getPassword());
    }

    private long pendentes(JdbcClient local, UUID ticketId) {
        return local.sql("SELECT count(*) FROM outbox WHERE ticket_id = :id AND enviado_em IS NULL")
                .param("id", ticketId).query(Long.class).single();
    }

    private List<UUID> eventos(JdbcClient central, UUID ticketId) {
        return central.sql("SELECT evento_id FROM movimento WHERE ticket_id = :id ORDER BY ordem")
                .param("id", ticketId).query(UUID.class).list();
    }

    private UUID emitirERegistrarSaida(HttpClient http, int porta, JsonMapper json) throws Exception {
        String base = "http://127.0.0.1:" + porta;
        var entrada = http.send(HttpRequest.newBuilder(URI.create(base + "/entradas"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"pista":"entrada-sem-central"}
                        """))
                .timeout(Duration.ofSeconds(5))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(entrada.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(json.readTree(entrada.body()).get("id").asText());

        var saida = http.send(HttpRequest.newBuilder(URI.create(base + "/tickets/" + id + "/saida"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .timeout(Duration.ofSeconds(5))
                .build(), HttpResponse.BodyHandlers.discarding());
        assertThat(saida.statusCode()).isEqualTo(200);
        return id;
    }
}
