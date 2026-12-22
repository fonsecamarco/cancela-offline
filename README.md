# Cancela Offline

Backend de portfólio em Java 21, Spring Boot e PostgreSQL. Simula as cancelas de um estacionamento que continua emitindo tickets e registrando entradas e saídas durante quedas de internet.

## Primeira versão

- Emitir um ticket na entrada e registrar a saída usando o mesmo ticket.
- Atender várias pistas ligadas ao mesmo banco local. A liberação simulada da cancela só acontece após a confirmação da gravação local.
- Enviar os movimentos ao banco central em segundo plano e retomar o envio após reconectar.
- Receber no banco local uma configuração publicada no central, como o nome de exibição de uma pista.

O cenário de demonstração é um estacionamento com duas instâncias de PostgreSQL, uma local e outra central. O projeto está na etapa de documentação inicial. A integração com cancelas físicas, pagamentos e interface gráfica fica fora do escopo desta versão.

## Como a sincronização funciona

A API grava o movimento e a pendência de envio na mesma transação local. A sincronização tenta entregar a pendência ao banco central. Se perder a conexão, mantém a pendência para tentar de novo. O identificador do evento impede que o reenvio registre o mesmo movimento duas vezes.

Veja [Arquitetura e sincronização](docs/arquitetura.md) para entender os dois sentidos do fluxo e os cenários de verificação. As convenções do repositório estão em [AGENTS.md](AGENTS.md).
