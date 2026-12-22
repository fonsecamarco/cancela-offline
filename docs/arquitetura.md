# Arquitetura e sincronização

## Incremento atual

A aplicação usa uma única fonte de dados, ligada ao PostgreSQL local. No `POST /entradas`, o serviço grava o ticket e a pendência de entrada na mesma transação. No `POST /tickets/{id}/saida`, grava o horário de saída e a respectiva pendência. A API retorna sucesso após a confirmação da operação. O `GET /tickets/{id}` consulta o estado atual do ticket.

A migração V2 acrescenta a coluna `saida_em`, que fica vazia nos tickets existentes. A saída usa um `UPDATE` condicionado a `saida_em IS NULL`. Quando duas transações disputam a mesma linha, o PostgreSQL reavalia essa condição após a confirmação da primeira. A outra requisição retorna `409 Conflict`. [Isolamento de transações no PostgreSQL](https://www.postgresql.org/docs/17/transaction-iso.html#XACT-READ-COMMITTED)

Cada pendência tem um UUID próprio e referencia o ticket que contém os dados do movimento. A tabela `outbox` permite uma pendência por tipo de movimento para cada ticket. A entrega das pendências e o fluxo de retorno do central são etapas futuras descritas abaixo.

## Dois bancos na prática

O PostgreSQL local roda na rede do estacionamento e atende as pistas. O PostgreSQL central guarda a cópia dos movimentos e publica configurações das pistas. Para a primeira versão, a mesma aplicação Spring Boot usa duas fontes de dados explícitas. O serviço de ticket usa a conexão local. A rotina de sincronização usa as duas conexões e abre transações separadas em cada banco. O ambiente de demonstração pode simular a queda da internet interrompendo o acesso ao banco central.

## Do estacionamento para o central

1. A API recebe o pedido de entrada ou saída. Em uma transação local, grava o movimento e registra uma pendência de envio na tabela de outbox.
2. Após a confirmação local, a API retorna o sucesso que permite à simulação emitir o ticket, quando for uma entrada, e liberar a cancela. Em Java com JDBC, a chamada local pode ser síncrona. A sincronização é executada em segundo plano.
3. A rotina lê as pendências e grava cada evento no central com seu identificador original. Depois de o central confirmar a transação, marca a pendência como concluída no local. Se cair entre essas duas etapas, a restrição de unicidade no central permite repetir a tentativa sem gravar duas vezes.

## Do central para o estacionamento

O nome de exibição de uma pista é um exemplo de dado editado no central. A alteração e sua pendência de entrega devem ser gravadas juntas no central. A rotina local busca as pendências, aplica a atualização no banco local de forma idempotente e só então confirma a entrega no central. A aplicação local continua com a última configuração recebida durante a queda de conexão. A entrega dessa configuração considera um único estacionamento consumidor na primeira versão.

## Cenários para demonstrar

- Desconectar o banco central e registrar uma entrada seguida de uma saída no banco local. Reconectar e confirmar que ambos os movimentos chegaram ao central em ordem.
- Simular uma falha depois de gravar no central e antes de confirmar a pendência no local. Repetir o envio e verificar que existe apenas um registro do evento no central.
- Publicar uma mudança de configuração no central e confirmar que o estacionamento a recebe após reconectar.
- Enviar duas solicitações concorrentes de saída para o mesmo ticket. Verificar que somente uma saída é registrada.
