# Cancela Offline

Backend de portfólio em Java 21, Spring Boot e PostgreSQL. Simula as cancelas de um estacionamento que continua operando durante quedas de internet.

## O que já funciona

A API emite um ticket na entrada e aceita uma única saída por ticket. Em cada operação, o movimento e a pendência de envio são gravados na mesma transação do PostgreSQL local. A API responde com sucesso após a confirmação. O ticket pode ser consultado pelo mesmo identificador após reiniciar a aplicação. As entradas e saídas pendentes são enviadas em segundo plano ao PostgreSQL central. Quando a conexão volta, a aplicação retoma o envio sem duplicar eventos.

## Executar localmente

Use JDK 21 e Docker com Compose. O Maven Wrapper baixa o Maven na primeira execução. Os exemplos usam PowerShell. Em Linux e macOS, use `./mvnw` no lugar de `.\mvnw.cmd`.

```powershell
.\mvnw.cmd verify
docker compose up -d --wait
java -jar target/cancela-offline-0.1.0-SNAPSHOT.jar
```

O comando `verify` compila, executa os testes de integração com PostgreSQL no Testcontainers e empacota a aplicação. No Compose, `postgres` atende em `127.0.0.1:55432` e `postgres-central` em `127.0.0.1:55433`, cada um com seu volume. O Flyway migra o banco local na partida e o central quando há um primeiro envio a processar. A API atende em `http://127.0.0.1:8080`.

Para usar outros servidores, configure `CANCELA_DB_URL`, `CANCELA_DB_USUARIO` e `CANCELA_DB_SENHA` para o local e `CANCELA_CENTRAL_URL`, `CANCELA_CENTRAL_USUARIO` e `CANCELA_CENTRAL_SENHA` para o central. As credenciais padrão são para a demonstração. O intervalo entre execuções da sincronização é de `2s` e pode ser ajustado por `CANCELA_SYNC_INTERVALO`. Para executar só o fluxo local, use `CANCELA_SYNC_HABILITADA=false`.

## Emitir um ticket e registrar a saída

Em outro terminal, registre uma entrada.

```powershell
$resposta = Invoke-WebRequest -Uri http://127.0.0.1:8080/entradas -Method Post `
  -ContentType 'application/json' -Body '{"pista":"entrada-1"}'
$resposta.StatusCode
$ticket = $resposta.Content | ConvertFrom-Json
$ticket
```

O `POST /entradas` retorna `201 Created`, o cabeçalho `Location` com `/tickets/{id}` e um JSON com `id` (UUID), `pista` e `entradaEm` (data e hora em UTC). A pista aceita de 1 a 64 caracteres, com letras ASCII, números, hífen e sublinhado, e deve começar com letra ou número. Dados inválidos retornam `400 Bad Request`.

No terminal da aplicação, pressione Ctrl+C e execute novamente o comando `java -jar`, com o PostgreSQL em execução. No terminal em que emitiu o ticket, consulte o mesmo ID.

```powershell
Invoke-RestMethod "http://127.0.0.1:8080/tickets/$($ticket.id)"
```

Registre a saída usando o mesmo ticket.

```powershell
Invoke-RestMethod -Method Post "http://127.0.0.1:8080/tickets/$($ticket.id)/saida"
Invoke-RestMethod "http://127.0.0.1:8080/tickets/$($ticket.id)"
```

O `POST /tickets/{id}/saida` recebe o UUID no caminho e dispensa corpo. Retorna `200 OK` com os dados do ticket e `saidaEm` em UTC. Uma saída já registrada retorna `409 Conflict`, inclusive quando duas solicitações chegam ao mesmo tempo. Um ticket inexistente retorna `404 Not Found` e um UUID malformado retorna `400 Bad Request`.

O `GET /tickets/{id}` retorna `200 OK` com os dados atuais do ticket ou `404 Not Found` para um UUID ausente no banco. O campo `saidaEm` aparece depois da saída.

## Verificar a sincronização após uma queda

Pare o central com `docker compose stop postgres-central`. Para demonstrar também a partida sem o central, inicie apenas o serviço local com `docker compose up -d --wait postgres` antes de executar o JAR.

Com a aplicação em execução, emita um novo ticket na variável `$ticket` e registre a saída como na seção anterior. Consulte as pendências.

```powershell
docker compose exec -T postgres psql -U cancela -d cancela -c "SELECT id, tipo, enviado_em FROM outbox WHERE ticket_id = '$($ticket.id)';"
```

Os dois registros devem estar com `enviado_em` vazio. Religue o central e, após a próxima execução da rotina, consulte os dois bancos.

```powershell
docker compose up -d --wait postgres-central
docker compose exec -T postgres-central psql -U cancela -d cancela_central -c "SELECT ordem, evento_id, tipo, ocorrido_em FROM movimento WHERE ticket_id = '$($ticket.id)' ORDER BY ordem;"
docker compose exec -T postgres psql -U cancela -d cancela -c "SELECT id, tipo, enviado_em FROM outbox WHERE ticket_id = '$($ticket.id)';"
```

O central deve mostrar uma entrada seguida de uma saída, com os mesmos UUIDs da outbox. O local deve mostrar as duas confirmações em `enviado_em`. O teste de integração também força uma falha na confirmação local após a gravação central e verifica o reenvio.

Ao terminar, encerre a aplicação e use `docker compose down` para parar os serviços e preservar os volumes.

## Próximos incrementos

- Aplicar no banco local uma configuração publicada no central, como o nome de exibição de uma pista.

A integração com cancelas físicas, pagamentos e interface gráfica fica fora do escopo da primeira versão. Veja a [arquitetura da sincronização](docs/arquitetura.md) e as [convenções do repositório](AGENTS.md).
