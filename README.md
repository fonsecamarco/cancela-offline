# Cancela Offline

[![CI](https://github.com/fonsecamarco/cancela-offline/actions/workflows/ci.yml/badge.svg?branch=main&event=push)](https://github.com/fonsecamarco/cancela-offline/actions/workflows/ci.yml)

Backend de portfólio que simula uma cancela de estacionamento. A API registra entrada e saída mesmo quando o PostgreSQL central está indisponível. Quando a conexão volta, o estacionamento envia os movimentos pendentes e recebe os nomes de exibição atualizados das pistas.

**Stack** — Java 21, Spring Boot, Spring JDBC, Maven Wrapper, Flyway, PostgreSQL 17, Docker Compose, JUnit e Testcontainers.

![Demonstração no Compose: com o central parado, a API registra a entrada e a saída. Assim que o central volta, os dois movimentos chegam em ordem.](docs/demo-offline.gif)

## Como os dois bancos trabalham

| Sentido | O que acontece |
| --- | --- |
| Local → central | A API confirma o movimento e a pendência na mesma transação local. A rotina de envio usa o UUID da pendência como chave do evento no central, que descarta reenvios do mesmo UUID. A saída de um ticket só é enviada depois da confirmação da entrada. |
| Central → local | Cada publicação do nome de exibição recebe uma versão. O local aplica apenas uma versão mais recente e o central marca a entrega após a gravação local. Durante a queda, o estacionamento conserva o último nome recebido. |

A demonstração cobre um estacionamento consumidor. A API atende em loopback e a publicação das configurações é feita por SQL. A integração com cancelas físicas, pagamentos e interface gráfica fica fora do escopo. [Arquitetura e sincronização](docs/arquitetura.md) · [Convenções do repositório](AGENTS.md)

## Executar localmente

Use Git e Docker com Compose. O Dockerfile compila a aplicação com Java 21 e o Compose inicia a API com os dois bancos.

```sh
git clone https://github.com/fonsecamarco/cancela-offline.git
cd cancela-offline
docker compose up -d --build --wait
```

A API atende em `http://127.0.0.1:8080`. O banco local (`postgres`) fica em `127.0.0.1:55432` e o central (`postgres-central`) em `127.0.0.1:55433`, com volumes separados. O Flyway migra o local na partida e o central na primeira conexão bem-sucedida da rotina. A API espera apenas pelo banco local. Para demonstrar a partida com o central indisponível, rode `docker compose up -d --build --wait api` em um ambiente novo ou depois de `docker compose down`.

### Desenvolver com o JAR

Com JDK 21 e Docker, rode os testes e gere o JAR com o Maven Wrapper. Para executar a API no host, suba somente os bancos. Em Linux e macOS, use `./mvnw verify` no primeiro comando.

```powershell
.\mvnw.cmd verify
docker compose up -d --wait postgres postgres-central
java -jar target/cancela-offline-0.1.0-SNAPSHOT.jar
```

O `verify` executa os testes de integração com PostgreSQL no Testcontainers. Ao alternar do Compose completo para o JAR, rode `docker compose stop api` primeiro para liberar a porta 8080.

Para apontar para outros bancos, use `CANCELA_DB_URL`, `CANCELA_DB_USUARIO` e `CANCELA_DB_SENHA` para o local, e `CANCELA_CENTRAL_URL`, `CANCELA_CENTRAL_USUARIO` e `CANCELA_CENTRAL_SENHA` para o central. As credenciais do Compose são para demonstração local. O intervalo entre execuções é de `2s` (`CANCELA_SYNC_INTERVALO`). Use `CANCELA_SYNC_HABILITADA=false` para executar apenas o fluxo local.

## API HTTP

| Método e rota | Resposta |
| --- | --- |
| `POST /entradas` com `{"pista":"entrada-1"}` | `201 Created`, cabeçalho `Location` e ticket com `id`, `pista` e `entradaEm`. Retorna `400 Bad Request` para uma entrada inválida. |
| `POST /tickets/{id}/saida` sem corpo | `200 OK` com o ticket e `saidaEm`. Retorna `409 Conflict` se a saída já foi registrada e `404 Not Found` se o ticket não existe. |
| `GET /tickets/{id}` | `200 OK` com os dados do ticket, incluindo `saidaEm` após a saída, ou `404 Not Found` se o ticket não existe. |

O identificador de ticket é um UUID e pode ser consultado após reiniciar a aplicação. A API retorna `400 Bad Request` quando o identificador no caminho é inválido. As datas e horas são retornadas em UTC. O código da pista tem de 1 a 64 caracteres, começa com letra ASCII ou número e também aceita hífen e sublinhado nas posições seguintes.

## Demonstrar queda e reconexão

### 1. Entregar a configuração inicial

Com os três serviços rodando, execute os comandos abaixo em PowerShell na raiz do repositório. Antes do primeiro `INSERT`, confira a conclusão da migração central com `docker compose logs api`.

```powershell
docker compose exec -T postgres-central psql -U cancela -d cancela_central -c "INSERT INTO configuracao_pista (pista, nome_exibicao) VALUES ('entrada-1', 'Acesso principal') RETURNING versao;"
docker compose exec -T postgres psql -U cancela -d cancela -c "SELECT pista, nome_exibicao, versao FROM configuracao_pista WHERE pista = 'entrada-1';"
```

Repita a consulta local até aparecer `Acesso principal` com a versão retornada pelo central.

### 2. Registrar entrada e saída durante a queda

```powershell
docker compose stop postgres-central
$base = 'http://127.0.0.1:8080'
$entrada = Invoke-WebRequest -UseBasicParsing -Uri "$base/entradas" -Method Post `
  -ContentType 'application/json' -Body '{"pista":"entrada-1"}'
$id = ($entrada.Content | ConvertFrom-Json).id
$saida = Invoke-WebRequest -UseBasicParsing -Uri "$base/tickets/$id/saida" -Method Post
$entrada.StatusCode
$saida.StatusCode
Invoke-RestMethod "$base/tickets/$id"
```

A entrada deve retornar `201`, a saída `200` e a consulta deve mostrar o mesmo ticket com `saidaEm`. O banco local deve ter duas pendências com `enviado_em` vazio e conservar o nome `Acesso principal`.

```powershell
docker compose exec -T postgres psql -U cancela -d cancela -c "SELECT id, tipo, enviado_em FROM outbox WHERE ticket_id = '$id';"
docker compose exec -T postgres psql -U cancela -d cancela -c "SELECT pista, nome_exibicao, versao FROM configuracao_pista WHERE pista = 'entrada-1';"
```

### 3. Restabelecer a conexão e conferir os dois sentidos

```powershell
docker compose up -d --wait postgres-central
docker compose exec -T postgres-central psql -U cancela -d cancela_central -c "INSERT INTO configuracao_pista (pista, nome_exibicao) VALUES ('entrada-1', 'Acesso visitantes') RETURNING versao;"
```

Após a sincronização, consulte os dois bancos.

```powershell
docker compose exec -T postgres-central psql -U cancela -d cancela_central -c "SELECT ordem, evento_id, tipo FROM movimento WHERE ticket_id = '$id' ORDER BY ordem;"
docker compose exec -T postgres psql -U cancela -d cancela -c "SELECT id, tipo, enviado_em FROM outbox WHERE ticket_id = '$id';"
docker compose exec -T postgres psql -U cancela -d cancela -c "SELECT pista, nome_exibicao, versao FROM configuracao_pista WHERE pista = 'entrada-1';"
docker compose exec -T postgres-central psql -U cancela -d cancela_central -c "SELECT versao, nome_exibicao, entregue_em FROM configuracao_pista WHERE pista = 'entrada-1' ORDER BY versao;"
```

O central deve ter duas linhas na ordem entrada → saída, com os mesmos UUIDs da outbox. No local, as duas linhas devem ter `enviado_em` preenchido. A pista deve mostrar `Acesso visitantes` na nova versão, com a respectiva confirmação em `entregue_em` no central.

Neste roteiro, parar o central também interrompe as publicações, por isso o novo nome é publicado depois que o serviço volta. Para publicar **durante** a interrupção, mantenha o central ligado e bloqueie apenas o acesso da aplicação. O teste abaixo reproduz essa situação com um usuário de conexão exclusivo da aplicação no ambiente de teste.

```powershell
.\mvnw.cmd "-Dtest=SincronizacaoConfiguracoesTest" test
```

Para encerrar a demonstração e preservar os volumes, execute `docker compose down`.

## Verificações

A CI também sobe os três serviços com Compose, para o central e registra uma entrada e uma saída. Após religar o banco, o job confere os UUIDs e a ordem dos eventos no central e verifica que a outbox ficou sem pendências para o ticket.

A suíte tem nove testes de integração com PostgreSQL. Ela cobre entrada e saída, concorrência na saída, falha na confirmação, reconexão e reenvio, inclusive de uma configuração antiga. Com a confirmação local da entrada bloqueada no teste, o central recebeu 11 tentativas com o mesmo UUID e persistiu uma única linha para essa entrada.

Na execução do Compose mostrada no GIF, a entrada recebeu `201` e a saída `200` com o central parado, deixando duas pendências locais. Na volta, o mesmo contêiner da API enviou os dois eventos em ordem e a outbox ficou sem pendências para o ticket. A nova configuração de pista também chegou ao banco local. Em outra execução, a API iniciou com apenas o banco local e retornou `201` ao registrar uma entrada.

## Licença

[MIT](LICENSE)
