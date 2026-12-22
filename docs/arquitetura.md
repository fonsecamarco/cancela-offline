# Arquitetura e sincronização

## Incremento atual

A API usa a fonte de dados do PostgreSQL local. No `POST /entradas`, o serviço grava o ticket e a pendência de entrada na mesma transação. No `POST /tickets/{id}/saida`, grava o horário de saída e a respectiva pendência. A API retorna sucesso após a confirmação da operação. O `GET /tickets/{id}` consulta o estado atual do ticket.

A migração V2 acrescenta a coluna `saida_em`, que fica vazia nos tickets existentes. A saída usa um `UPDATE` condicionado a `saida_em IS NULL`. Quando duas transações disputam a mesma linha, o PostgreSQL reavalia essa condição após a confirmação da primeira. A outra requisição retorna `409 Conflict`. [Isolamento de transações no PostgreSQL](https://www.postgresql.org/docs/17/transaction-iso.html#XACT-READ-COMMITTED)

Cada pendência tem um UUID próprio e referencia o ticket que contém os dados do movimento. A tabela `outbox` permite uma pendência por tipo de movimento para cada ticket. A migração local V3 acrescenta `enviado_em`. Pendências preexistentes preservam os UUIDs e começam com esse campo vazio.

## Dois bancos na prática

O PostgreSQL local atende as pistas. O PostgreSQL central guarda a cópia dos movimentos. A API e a confirmação das pendências usam a fonte de dados local. A rotina agendada abre uma conexão central independente, com limites de tempo de conexão e leitura. A migração do central fica em `db/central` e roda na rotina de envio, depois que existe uma pendência. A partida da API depende apenas do banco local.

## Do estacionamento para o central

1. A rotina busca uma pendência local. A saída só fica elegível depois que a entrada daquele ticket tem `enviado_em`. Isso preserva a ordem mesmo com horários iguais e com leitores concorrentes da outbox.
2. A rotina grava um movimento no central com o UUID original e confirma a transação central. O UUID é a chave primária, e `ON CONFLICT (evento_id) DO NOTHING` descarta reenvios do mesmo evento. A coluna `ordem` permite verificar a sequência dos movimentos de cada ticket. [INSERT no PostgreSQL](https://www.postgresql.org/docs/17/sql-insert.html#SQL-ON-CONFLICT)
3. Depois do commit central, um comando local separado preenche `enviado_em`. Se a conexão falhar nesse intervalo, a próxima tentativa usa o mesmo UUID. O envio não mantém transações nem bloqueios no banco local durante a chamada ao central.

A demonstração conserva as linhas da outbox e os volumes dos dois bancos. O fluxo retoma pendências após desconexões e reinícios que preservam os dados. Restaurar o central a partir de uma cópia anterior exigiria reenviar também os movimentos já confirmados.

## Planejado para o próximo incremento

O nome de exibição de uma pista é um exemplo de dado editado no central. A alteração e sua pendência de entrega devem ser gravadas juntas no central. A rotina local busca as pendências, aplica a atualização no banco local de forma idempotente e só então confirma a entrega no central. A aplicação local continua com a última configuração recebida durante a queda de conexão. A entrega dessa configuração considera um único estacionamento consumidor na primeira versão.

## Cenários para demonstrar

- Desconectar o banco central e registrar uma entrada seguida de uma saída no banco local. Reconectar e confirmar que ambos os movimentos chegaram ao central em ordem.
- Simular uma falha depois de gravar no central e antes de confirmar a pendência no local. Repetir o envio e verificar que existe apenas um registro do evento no central.
- Enviar duas solicitações concorrentes de saída para o mesmo ticket. Verificar que somente uma saída é registrada.
