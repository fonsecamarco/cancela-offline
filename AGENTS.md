# Guia de trabalho do Cancela Offline

## Escopo e linguagem

- Mantenha o código legível, com responsabilidades claras e regras de negócio verificáveis por testes. Use Java 21, Spring Boot, Maven e PostgreSQL.
- Escreva a documentação, as mensagens de commits e os nomes de domínio em português. Preserve as convenções de Java e os nomes das APIs das bibliotecas. Em identificadores Java, use português sem acentos.
- Estruture a API em controller, service e repository. Valide os dados de entrada na API e aplique as regras de negócio no service. Use injeção por construtor e mantenha as entidades de persistência fora do contrato HTTP.
- Use migrações versionadas para o esquema de cada banco. Atualize o README quando o modo de execução, o contrato HTTP ou o escopo mudar.

## Persistência e sincronização

- Confirme a transação local antes de retornar sucesso para uma entrada ou saída. Grave o movimento e sua pendência de envio nessa mesma transação.
- Mantenha a conexão central fora do atendimento da cancela. A aplicação local precisa iniciar e atender mesmo quando o PostgreSQL central estiver indisponível.
- Use um identificador estável para cada evento, garanta sua unicidade no destino e confirme a entrega na origem só depois da confirmação no destino. Preserve a ordem de entrada e saída quando os dois movimentos pertencerem ao mesmo ticket.
- Cada tipo de dado tem um lado responsável por alterações. A cópia recebida do outro banco deve ser aplicada sem gerar uma nova pendência de envio.
- Com a aplicação disponível, verifique queda e retorno da conexão central, reenvio sem duplicação e concorrência nos fluxos que alteram o mesmo ticket. Use PostgreSQL nos testes que dependem de transações, travas ou restrições de unicidade. Informe o que foi verificado e o que ficou pendente.

## Commits atômicos

- Cada commit deve ter um único objetivo e incluir os arquivos e testes necessários para verificar a mudança. Preserve as alterações locais e revise o diff antes de commitar.
- Siga Conventional Commits. Use o tipo em inglês e a descrição em português. O escopo é opcional.

```text
docs: documenta o fluxo de sincronização
feat(ticket): registra a entrada de veículos
fix(sync): evita duplicação ao reenviar eventos
```
