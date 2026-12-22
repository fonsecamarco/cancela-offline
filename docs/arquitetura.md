# Arquitetura e sincronização

## Incremento atual

A API usa a fonte de dados do PostgreSQL local. No `POST /entradas`, o serviço grava o ticket e a pendência de entrada na mesma transação. No `POST /tickets/{id}/saida`, grava o horário de saída e a respectiva pendência. A API retorna sucesso após a confirmação da operação. O `GET /tickets/{id}` consulta o estado atual do ticket.

A migração V2 acrescenta a coluna `saida_em`, que fica vazia nos tickets existentes. A saída usa um `UPDATE` condicionado a `saida_em IS NULL`. Quando duas transações disputam a mesma linha, o PostgreSQL reavalia essa condição após a confirmação da primeira. A outra requisição retorna `409 Conflict`. [Isolamento de transações no PostgreSQL](https://www.postgresql.org/docs/17/transaction-iso.html#XACT-READ-COMMITTED)

Cada pendência tem um UUID próprio e referencia o ticket que contém os dados do movimento. A tabela `outbox` permite uma pendência por tipo de movimento para cada ticket. A migração local V3 acrescenta `enviado_em`. Pendências preexistentes preservam os UUIDs e começam com esse campo vazio.

## Dois bancos na prática

O PostgreSQL local atende as pistas. O PostgreSQL central guarda a cópia dos movimentos e é a origem das configurações das pistas. A API usa a fonte de dados local. As duas rotinas agendadas usam conexões centrais independentes, com limites de tempo de conexão e leitura. Elas compartilham a migração do central em `db/central`, executada em segundo plano. A partida da API depende apenas do banco local. Depois de migrar o esquema, uma falha na confirmação de um fluxo mantém o outro agendamento livre para operar.

## Do estacionamento para o central

1. A rotina busca uma pendência local. A saída só fica elegível depois que a entrada daquele ticket tem `enviado_em`. Isso preserva a ordem mesmo com horários iguais e com leitores concorrentes da outbox.
2. A rotina grava um movimento no central com o UUID original e confirma a transação central. O UUID é a chave primária, e `ON CONFLICT (evento_id) DO NOTHING` descarta reenvios do mesmo evento. A coluna `ordem` permite verificar a sequência dos movimentos de cada ticket. [INSERT no PostgreSQL](https://www.postgresql.org/docs/17/sql-insert.html#SQL-ON-CONFLICT)
3. Depois do commit central, um comando local separado preenche `enviado_em`. Se a conexão falhar nesse intervalo, a próxima tentativa usa o mesmo UUID. O envio não mantém transações nem bloqueios no banco local durante a chamada ao central.

A demonstração conserva as linhas da outbox e os volumes dos dois bancos. O fluxo retoma pendências após desconexões e reinícios que preservam os dados. Restaurar o central a partir de uma cópia anterior exigiria reenviar também os movimentos já confirmados.

## Do central para o estacionamento

1. O publicador insere uma linha em `configuracao_pista` no central. A mesma linha contém o nome, a versão gerada pelo banco e a pendência de entrega (`entregue_em` vazio). A publicação e a pendência são confirmadas juntas nesse único `INSERT`.
2. A rotina busca as publicações pendentes. No banco local, grava uma linha por pista e só troca seu nome se a versão recebida for maior. A comparação é parte do `ON CONFLICT` no PostgreSQL, sob disputa pela mesma linha. A aplicação da configuração escreve apenas na tabela local de configurações. [INSERT no PostgreSQL](https://www.postgresql.org/docs/17/sql-insert.html#SQL-ON-CONFLICT)
3. Após a transação local, a rotina preenche `entregue_em` no central para aquela versão. Repetir uma publicação igual ou antiga preserva o nome atual e ainda permite confirmar a entrega. Durante a queda, as consultas locais retornam a última versão que chegou.

O campo `entregue_em` representa a confirmação de um único estacionamento. Cada mudança de nome é uma nova publicação no central.

## Cenários para demonstrar

- Desconectar o banco central e registrar uma entrada seguida de uma saída no banco local. Reconectar e confirmar que ambos os movimentos chegaram ao central em ordem.
- Simular uma falha depois de gravar no central e antes de confirmar a pendência no local. Repetir o envio e verificar que existe apenas um registro do evento no central.
- Enviar duas solicitações concorrentes de saída para o mesmo ticket. Verificar que somente uma saída é registrada.
- Publicar uma nova versão enquanto a aplicação está sem acesso ao central. Conferir o nome antigo no local, restaurar a conexão e verificar o nome novo e a confirmação no central.
