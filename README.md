# Cancela Offline

Backend de portfólio em Java 21, Spring Boot e PostgreSQL. Simula as cancelas de um estacionamento que continua operando durante quedas de internet.

## O que já funciona

A API registra a entrada do veículo e emite um ticket. O ticket e a pendência de envio são gravados juntos no PostgreSQL local. A API responde com sucesso após a confirmação dessa transação. O ticket pode ser consultado pelo mesmo identificador após reiniciar a aplicação.

## Executar localmente

Use JDK 21 e Docker com Compose. O Maven Wrapper baixa o Maven na primeira execução. Os exemplos usam PowerShell. Em Linux e macOS, use `./mvnw` no lugar de `.\mvnw.cmd`.

```powershell
.\mvnw.cmd verify
docker compose up -d --wait
java -jar target/cancela-offline-0.1.0-SNAPSHOT.jar
```

O comando `verify` compila, executa os testes de integração em um PostgreSQL temporário do Testcontainers e empacota a aplicação. O Compose sobe o PostgreSQL da demonstração em `127.0.0.1:55432` com um volume nomeado. O Flyway aplica a primeira migração na inicialização. A API atende em `http://127.0.0.1:8080`.

Para usar outro PostgreSQL, configure `CANCELA_DB_URL` (URL JDBC), `CANCELA_DB_USUARIO` e `CANCELA_DB_SENHA`. As credenciais padrão são para a demonstração local.

## Emitir um ticket e verificar a persistência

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

O `GET /tickets/{id}` retorna `200 OK` com os mesmos dados ou `404 Not Found` para um UUID ausente no banco. Ao terminar, encerre a aplicação e use `docker compose down` para parar o PostgreSQL e manter o volume.

## Próximos incrementos

- Registrar a saída usando o ticket emitido na entrada.
- Enviar os movimentos ao PostgreSQL central em segundo plano e retomar o envio após reconectar.
- Aplicar no banco local uma configuração publicada no central, como o nome de exibição de uma pista.

A integração com cancelas físicas, pagamentos e interface gráfica fica fora do escopo da primeira versão. Veja a [arquitetura da sincronização](docs/arquitetura.md) e as [convenções do repositório](AGENTS.md).
