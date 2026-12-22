package br.com.marcofonseca.cancelaoffline.ticket;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "cancela.sincronizacao.habilitada=false")
class TicketApiTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @LocalServerPort
    int porta;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    PlatformTransactionManager transacoes;

    @Test
    void confirmaTicketEPendenciaAntesDeRetornarSucesso() throws Exception {
        try (HttpClient cliente = HttpClient.newHttpClient()) {
            var resposta = registrar(cliente, """
                    {"pista":"entrada-1"}
                    """);

            assertThat(resposta.statusCode()).isEqualTo(201);
            var ticket = json.readTree(resposta.body());
            UUID id = UUID.fromString(ticket.get("id").asText());
            String localizacao = resposta.headers().firstValue("Location").orElseThrow();
            assertThat(localizacao).isEqualTo("/tickets/" + id);
            assertThat(ticket.get("pista").asText()).isEqualTo("entrada-1");
            assertThat(ticket.has("saidaEm")).isFalse();
            assertThat(Instant.parse(ticket.get("entradaEm").asText())).isBeforeOrEqualTo(Instant.now());

            assertThat(jdbc.sql("""
                    SELECT tipo FROM outbox WHERE ticket_id = :id
                    """)
                    .param("id", id)
                    .query(String.class)
                    .single()).isEqualTo("ENTRADA_REGISTRADA");

            var consulta = consultar(cliente, localizacao);
            assertThat(consulta.statusCode()).isEqualTo(200);
            assertThat(json.readTree(consulta.body())).isEqualTo(ticket);
        }
    }

    @Test
    void rejeitaEntradaInvalidaSemGravarTicket() throws Exception {
        long ticketsAntes = contarTickets();
        try (HttpClient cliente = HttpClient.newHttpClient()) {
            assertThat(registrar(cliente, "{}").statusCode()).isEqualTo(400);
            assertThat(registrar(cliente, """
                    {"pista":" "}
                    """).statusCode()).isEqualTo(400);
            assertThat(registrar(cliente, "{\"pista\":\"" + "a".repeat(65) + "\"}").statusCode())
                    .isEqualTo(400);
        }
        assertThat(contarTickets()).isEqualTo(ticketsAntes);
    }

    @Test
    void informaQuandoTicketNaoExiste() throws Exception {
        try (HttpClient cliente = HttpClient.newHttpClient()) {
            assertThat(consultar(cliente, "/tickets/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void registraUmaUnicaSaidaQuandoDuasRequisicoesConcorrem() throws Exception {
        try (HttpClient cliente = HttpClient.newHttpClient()) {
            var entrada = registrar(cliente, """
                    {"pista":"entrada-concorrente"}
                    """);
            assertThat(entrada.statusCode()).isEqualTo(201);
            var ticketAberto = json.readTree(entrada.body());
            UUID id = UUID.fromString(ticketAberto.get("id").asText());

            // Mantém as duas requisições em espera no banco antes de liberar a linha.
            var respostas = new TransactionTemplate(transacoes).execute(status -> {
                jdbc.sql("SELECT id FROM ticket WHERE id = :id FOR NO KEY UPDATE")
                        .param("id", id)
                        .query(UUID.class)
                        .single();

                var primeira = cliente.sendAsync(pedidoSaida(id.toString()), HttpResponse.BodyHandlers.ofString());
                var segunda = cliente.sendAsync(pedidoSaida(id.toString()), HttpResponse.BodyHandlers.ofString());

                await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                        assertThat(jdbc.sql("""
                                SELECT count(*) FROM pg_stat_activity
                                WHERE datname = current_database()
                                  AND wait_event_type = 'Lock'
                                  AND query LIKE 'UPDATE ticket%'
                                """)
                                .query(Long.class)
                                .single()).isEqualTo(2));
                return List.of(primeira, segunda);
            });

            var primeira = respostas.get(0).get(10, TimeUnit.SECONDS);
            var segunda = respostas.get(1).get(10, TimeUnit.SECONDS);
            assertThat(List.of(primeira.statusCode(), segunda.statusCode()))
                    .containsExactlyInAnyOrder(200, 409);
            var ticketFechado = json.readTree(primeira.statusCode() == 200 ? primeira.body() : segunda.body());
            assertThat(ticketFechado.get("id")).isEqualTo(ticketAberto.get("id"));
            assertThat(ticketFechado.get("pista")).isEqualTo(ticketAberto.get("pista"));
            assertThat(ticketFechado.get("entradaEm")).isEqualTo(ticketAberto.get("entradaEm"));
            Instant saidaEm = Instant.parse(ticketFechado.get("saidaEm").asText());

            var consulta = consultar(cliente, "/tickets/" + id);
            assertThat(consulta.statusCode()).isEqualTo(200);
            assertThat(json.readTree(consulta.body())).isEqualTo(ticketFechado);

            assertThat(jdbc.sql("SELECT saida_em FROM ticket WHERE id = :id")
                    .param("id", id).query(OffsetDateTime.class).single().toInstant()).isEqualTo(saidaEm);
            assertThat(pendencias(id)).containsExactlyInAnyOrder("ENTRADA_REGISTRADA", "SAIDA_REGISTRADA");
        }
    }

    @Test
    void rejeitaSaidaComTicketInexistenteOuIdentificadorInvalido() throws Exception {
        try (HttpClient cliente = HttpClient.newHttpClient()) {
            var inexistente = cliente.send(pedidoSaida(UUID.randomUUID().toString()),
                    HttpResponse.BodyHandlers.discarding());
            var invalido = cliente.send(pedidoSaida("invalido"), HttpResponse.BodyHandlers.discarding());

            assertThat(inexistente.statusCode()).isEqualTo(404);
            assertThat(invalido.statusCode()).isEqualTo(400);
        }
    }

    @Test
    void falhaNaConfirmacaoDaPendenciaImpedeRegistrarSaida() throws Exception {
        try (HttpClient cliente = HttpClient.newHttpClient()) {
            var entrada = registrar(cliente, """
                    {"pista":"entrada-falha-saida"}
                    """);
            assertThat(entrada.statusCode()).isEqualTo(201);
            var ticket = json.readTree(entrada.body());
            UUID id = UUID.fromString(ticket.get("id").asText());

            forcarFalhaNaConfirmacao();
            try {
                var saida = cliente.send(pedidoSaida(id.toString()), HttpResponse.BodyHandlers.discarding());
                assertThat(saida.statusCode()).isEqualTo(500);
                assertThat(json.readTree(consultar(cliente, "/tickets/" + id).body())).isEqualTo(ticket);
                assertThat(pendencias(id)).containsExactly("ENTRADA_REGISTRADA");
            } finally {
                removerFalhaNaConfirmacao();
            }

            var novaTentativa = cliente.send(pedidoSaida(id.toString()), HttpResponse.BodyHandlers.discarding());
            assertThat(novaTentativa.statusCode()).isEqualTo(200);
            assertThat(pendencias(id)).containsExactlyInAnyOrder("ENTRADA_REGISTRADA", "SAIDA_REGISTRADA");
        }
    }

    @Test
    void falhaNaConfirmacaoDaPendenciaImpedeEmissaoDoTicket() throws Exception {
        long ticketsAntes = contarTickets();
        long pendenciasAntes = jdbc.sql("SELECT count(*) FROM outbox").query(Long.class).single();

        forcarFalhaNaConfirmacao();
        try (HttpClient cliente = HttpClient.newHttpClient()) {
            var resposta = registrar(cliente, """
                    {"pista":"entrada-falha"}
                    """);
            assertThat(resposta.statusCode()).isEqualTo(500);
            assertThat(resposta.headers().firstValue("Location")).isEmpty();
            assertThat(contarTickets()).isEqualTo(ticketsAntes);
            assertThat(jdbc.sql("SELECT count(*) FROM outbox").query(Long.class).single())
                    .isEqualTo(pendenciasAntes);
        } finally {
            removerFalhaNaConfirmacao();
        }
    }

    private void forcarFalhaNaConfirmacao() {
        jdbc.sql("""
                CREATE FUNCTION rejeitar_pendencia() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'Falha de commit simulada';
                END
                $$
                """).update();
        // A restrição adiada permite o INSERT e força a falha só no commit.
        jdbc.sql("""
                CREATE CONSTRAINT TRIGGER falha_no_commit
                AFTER INSERT ON outbox DEFERRABLE INITIALLY DEFERRED
                FOR EACH ROW EXECUTE FUNCTION rejeitar_pendencia()
                """).update();
    }

    private void removerFalhaNaConfirmacao() {
        jdbc.sql("DROP TRIGGER falha_no_commit ON outbox").update();
        jdbc.sql("DROP FUNCTION rejeitar_pendencia()").update();
    }

    private List<String> pendencias(UUID ticketId) {
        return jdbc.sql("SELECT tipo FROM outbox WHERE ticket_id = :id")
                .param("id", ticketId)
                .query(String.class)
                .list();
    }

    private HttpRequest pedidoSaida(String id) {
        return HttpRequest.newBuilder(uri("/tickets/" + id + "/saida"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
    }

    private long contarTickets() {
        return jdbc.sql("SELECT count(*) FROM ticket").query(Long.class).single();
    }

    private HttpResponse<String> registrar(HttpClient cliente, String pedido) throws Exception {
        var requisicao = HttpRequest.newBuilder(uri("/entradas"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(pedido))
                .build();
        return cliente.send(requisicao, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> consultar(HttpClient cliente, String caminho) throws Exception {
        var requisicao = HttpRequest.newBuilder(uri(caminho)).build();
        return cliente.send(requisicao, HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String caminho) {
        return URI.create("http://127.0.0.1:" + porta + caminho);
    }
}
