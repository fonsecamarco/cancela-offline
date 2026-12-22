package br.com.marcofonseca.cancelaoffline.ticket;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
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
    void falhaNaConfirmacaoDaPendenciaImpedeEmissaoDoTicket() throws Exception {
        long ticketsAntes = contarTickets();
        long pendenciasAntes = jdbc.sql("SELECT count(*) FROM outbox").query(Long.class).single();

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
            jdbc.sql("DROP TRIGGER falha_no_commit ON outbox").update();
            jdbc.sql("DROP FUNCTION rejeitar_pendencia()").update();
        }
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
