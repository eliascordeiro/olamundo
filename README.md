# Nexo Business - API

Spring Boot 4, Java 21, Spring Security, PostgreSQL e MongoDB. Autenticacao por sessao opaca
em cookie HttpOnly, sem JWT no navegador. Senhas recebem BCrypt com custo 12.
Usuarios e sessoes sao persistidos no MongoDB; o indice unico de e-mail e o
indice TTL de sessoes sao criados na inicializacao. A expiracao tambem e
verificada em cada leitura, independentemente do monitor TTL.

## Etapa 1 - fundacao multiloja

Monolito modular, sem microservicos. O modulo `stores` separa API, aplicacao,
dominio e infraestrutura JDBC. PostgreSQL guarda lojas e vinculos; Flyway
versiona o esquema. MongoDB continua responsavel por usuarios e sessoes,
sem migrar, apagar ou atribuir dados antigos a uma loja automaticamente.
Essa convivencia e transitoria, nao uma recomendacao de dois bancos para todos
os futuros modulos. Pedidos, estoque e pagamentos devem usar o nucleo relacional.

O mural usado para testar MongoDB foi removido, incluindo GET/POST
`/api/mensagens`, modelo e repositorio. Autenticacao e sessoes ainda dependem
do MongoDB: mantenha o servico e as variaveis existentes no Railway.
Esta remocao nao apaga colecoes ou dados antigos e nao exige migracao SQL.
Retirar MongoDB requer uma migracao separada de contas/sessoes, preservando
IDs dos usuarios referenciados nas lojas, pedidos e auditoria.

Uma conta participa de varias lojas, com papel por vinculo. Criar uma loja
atribui OWNER ao criador; somente OWNER pode listar ou adicionar membros
existentes como MANAGER ou STAFF. As permissoes de catalogo da etapa 2
estao descritas abaixo; papeis nunca valem globalmente para outras lojas.

O backend resolve o ID imutavel do usuario pela sessao, nunca pelo corpo da
requisicao. Listagens retornam apenas lojas com vinculo; acessar uma loja sem
vinculo retorna 404. Permissoes sao consultadas no PostgreSQL a cada operacao,
sem transformar OWNER em uma autoridade global na sessao MongoDB.

| Metodo | Rota | Acesso |
| --- | --- | --- |
| POST | `/api/stores` | Autenticado + CSRF; cria loja e OWNER na mesma transacao |
| GET | `/api/stores?page=0&size=20` | Somente lojas do usuario; size de 1 a 100 |
| GET | `/api/stores/{storeId}` | Membro da loja |
| GET | `/api/stores/{storeId}/members?page=0&size=20` | OWNER |
| POST | `/api/stores/{storeId}/members` | OWNER + CSRF; `{"email":"conta@example.com","role":"STAFF"}` |

Listagens usam `{content, page, size, hasNext}` com ordenacao estavel.
IDs de lojas sao UUID. Ainda nao existem exclusao de lojas, remocao de membros,
convites por e-mail, transferencia de propriedade ou alteracao de papeis.
Vinculos duplicados retornam 409 e nao alteram a permissao existente.
Nao ha FK entre PostgreSQL e MongoDB: eventual exclusao de contas precisara
de um fluxo explicito que trate seus vinculos.

## Equipe e vendedores - primeira entrega comercial

O modulo `salespeople` adiciona o cadastro comercial por loja, separado da conta
de login e do papel de membro. Somente OWNER pode consultar e administrar.
MANAGER e STAFF recebem 403; nao membros recebem 404. Os perfis existentes
nao foram ampliados. Nenhuma senha, usuario ou dado legado foi importado.

Prefixo: `/api/stores/{storeId}/salespeople`.

| Metodo | Sufixo | Contrato |
| --- | --- | --- |
| GET | `?page=0&size=20` | Lista ativos e inativos; size 1..100, ordenacao por criacao/ID |
| GET | `/{id}` | Consulta cadastro da loja, inclusive inativo |
| POST | nenhum | `{"requestId":"UUID","name":"Nome do vendedor"}`; retorna 200 |
| POST | `/{id}` | `{"name":"Nome corrigido","active":false,"version":0}` |
| POST | `/{id}/account` | `{"email":"membro@example.com","version":0}`; email vazio ou null desvincula |

Todos os POST exigem sessao e CSRF. Nome e normalizado com strip e deve ter
2..120 caracteres. Novos vendedores ficam ativos e sem conta vinculada.
O requestId torna-se o ID comercial; repeti-lo com o mesmo nome original e
ator devolve o cadastro atual sem duplicar, mesmo apos edicoes. Reutiliza-lo
com outro nome/ator retorna 409.

O vinculo por e-mail exige conta existente e membership na mesma loja.
Nao cria conta nem membership e nao muda permissoes. Cada conta pode estar
vinculada a um vendedor por loja, inclusive inativo; em outra loja o vinculo
e independente. Email de conta inexistente ou nao membro retorna 404 com a
mesma mensagem; duplicacao retorna 409.

Edicoes e vinculos recebem a versao lida; cada alteracao incrementa a versao.
Escrita concorrente/desatualizada retorna 409 sem sobrescrever dados. Se uma
resposta de edicao/vinculo se perder, consulte o cadastro novamente antes
de outra alteracao; nao ha repeticao automatica desses POST.

Respostas incluem `id`, `storeId`, `name`, `active`, `userId` opcional,
`version`, `createdBy`, `createdAt`, `updatedBy`, `updatedAt`. A autoria e
resolvida pela sessao. Esses campos registram criacao/ultima alteracao,
nao um historico imutavel de todas as edicoes.

A V6 cria somente `salespeople`, com FK para loja, FK opcional para membership
da mesma loja e unicidade do vinculo por loja. Nao altera dados existentes.
Nao ha exclusao fisica, concessao/revogacao de acesso, convite, calculo de
comissao nem atribuicao de vendedor aos pedidos internos nesta entrega.
Inativar o cadastro comercial **nao bloqueia login nem revoga permissoes**.
Permissoes detalhadas e migracao de usuarios ativos sao etapas futuras.

### Acesso do vendedor as lojas do proprietario

`POST /api/stores/{storeId}/salespeople/{id}/access` (OWNER + CSRF):
`{"email":"...","version":0,"stores":[{"storeId":"UUID","role":"STAFF"}]}`.
Escolhe, por loja, o perfil `STAFF` ou `MANAGER`; a loja do cadastro deve estar
na lista e o ator deve ser OWNER de todas (404 caso contrario; nada e gravado).

- **E-mail com conta:** inclui o vinculo nas lojas escolhidas, cria (ou reaproveita)
  um cadastro de vendedor ligado a conta em cada loja e liga o cadastro atual.
  Quem ja e membro **mantem o perfil atual** (sem promover nem rebaixar).
  Versao desatualizada ou conta ja ligada a outro vendedor da loja retorna 409
  e desfaz tudo.
- **E-mail sem conta:** nada e criado; devolve `inviteToken` (uma unica vez, 7 dias,
  uso unico; so o hash fica no banco, tabelas `seller_invites*`, V8). Novo convite
  do mesmo proprietario para o mesmo e-mail invalida o anterior. Nao ha envio de e-mail.
- `POST /api/seller-invites/accept` (publico + CSRF + limite de tentativas):
  `{"token","name","password"}` cria a conta (senha definida pelo proprio vendedor)
  ou usa a existente e aplica as concessoes, apenas nas lojas que quem convidou
  ainda administra (410 se nenhuma). Respostas de vendedor incluem `accountEmail`.
- `/account` continua existindo para ligar/desligar apenas o cadastro comercial.

### Validacao no Railway apos publicar front e back

Sem novas variaveis de ambiente; mantenha PostgreSQL, MongoDB e o Flyway.
Confirme a aplicacao da V6 nos logs e `/api/health` com status UP.
Entre como proprietario, selecione a loja e abra **Equipe e vendedores**.
Cadastre, edite, vincule uma conta ja membro e inative o vendedor.
Confira que a conta mantem o mesmo acesso. Outra loja nao deve exibir esse
vendedor; MANAGER/STAFF nao devem conseguir administrar nem pela API.
O Swagger autenticado documenta as novas rotas quando habilitado.
Isso e um roteiro de aceite, nao uma certificacao de deploy ja executado.

## Administracao da plataforma - proprietarios (Super)

Console separado da operacao das lojas. O **Super** e uma conta comum cujo e-mail
consta em `SUPER_ADMIN_EMAILS` (lista separada por virgulas; vazia por padrao, ou
seja, ninguem e Super). `GET /api/auth/me` devolve `platformAdmin`. O Super **nao
herda acesso as lojas**: so administra proprietarios em `/api/platform`.

| Metodo | Rota | Acesso |
| --- | --- | --- |
| GET | `/api/platform/owners?page=0&size=20` | Super |
| POST | `/api/platform/owners` | Super + CSRF; `{"requestId":"UUID","name":"...","email":"opcional"}` |
| POST | `/api/platform/owners/{id}/invite` | Super + CSRF; `{"email":"dono@example.com"}` |
| POST | `/api/platform/invites/accept` | Publico + CSRF + limite de tentativas; `{"token","name","password"}` |

- Nao Super recebe 403; anonimo, 401. O `requestId` torna a criacao reenviavel
  sem duplicar (mesmos dados) e retorna 409 se reutilizado com outros dados.
- Estados: `PENDING` (sem e-mail), `INVITED` (convite emitido), `ACTIVE` (conta
  vinculada). Se o e-mail ja tiver conta, o proprietario e ativado na hora, sem convite.
- O convite e um token de uso unico, valido por 7 dias, devolvido **uma unica vez**
  ao Super (o banco guarda apenas o hash SHA-256). Nao ha envio de e-mail nesta
  entrega: o Super entrega o link ao proprietario. Novo convite invalida os anteriores.
  O proprietario define a propria senha (BCrypt); nenhuma senha e criada pelo Super.
- Um e-mail/conta so pode pertencer a um proprietario (409 em duplicidade).
- **Somente proprietario ativo cria lojas** (`POST /api/stores` retorna 403 para
  as demais contas, inclusive o Super). Quem ja e OWNER de lojas as mantem.
  `GET /api/auth/me` devolve `platformOwner` para o front-end exibir a tela de
  criacao. Contas comuns continuam podendo ser vinculadas a lojas por um OWNER.
- A V7 cria `platform_owners` e `platform_owner_invites` e semeia **Móveis Murimel**
  como `PENDING`, sem e-mail, conta, lojas ou dados. Nao ha importacao do legado;
  associar lojas ao proprietario e a carga do Murimel sao etapas futuras. Hoje o
  proprietario ativo cria suas lojas pela API/telas existentes (vira OWNER delas).

No Railway defina `SUPER_ADMIN_EMAILS` com o e-mail da conta Super (cadastre-a
antes pela tela normal) e publique o backend antes do frontend.

## Clientes (da empresa)

Clientes pertencem a **empresa** (o proprietario ativo da plataforma) e valem para todas as
lojas dela. A V10 adiciona `stores.owner_id`: lojas existentes herdam a empresa do proprietario
ativo que e OWNER delas, e toda loja nova criada por um proprietario ativo ja nasce com ela.
Loja sem empresa responde 409 nas rotas de clientes. **Qualquer membro da loja (OWNER, MANAGER ou
STAFF) consulta, cadastra e edita**; nao membros recebem 404; clientes de outra empresa nunca aparecem.

| Metodo | Rota | Contrato |
| --- | --- | --- |
| GET | `/api/stores/{storeId}/customers?q=&page=0&size=20` | Busca por nome (contem), CPF/CNPJ (prefixo) ou telefone (digitos); ordenacao por nome |
| GET | `/api/stores/{storeId}/customers/{id}` | Consulta |
| POST | `/api/stores/{storeId}/customers` | `{"requestId":"UUID","name":"...", ...campos}`; reenvio seguro; retorna 200 |
| POST | `/api/stores/{storeId}/customers/{id}` | `{"version":0,"name":"...", ...campos}`; substitui todos os campos editaveis |

Campos: `name` (2..120, obrigatorio), `document` (CPF/CNPJ **valido** pelos digitos verificadores; aceita
mascara e e guardado so com digitos), `rg`, `stateRegistration`, `birthDate`, `phone`, `mobile`, `email`,
`zip` (8 digitos), `street`, `number`, `complement`, `neighborhood`, `city`, `state` (UF), `ibge`.
Um CPF/CNPJ por empresa (409 em duplicidade; clientes sem documento podem coexistir). Edicao concorrente
retorna 409. `customer_legacy_codes` guarda os codigos do sistema antigo (varios podem apontar para um cliente).
Nao ha exclusao. Dados de credito (salario, filiacao, conjuge, empresa, referencias) nao existem no modelo (LGPD).

## Fornecedores e grupos de produtos (da empresa)

Como os clientes, pertencem a **empresa** (`stores.owner_id`) e valem para todas as lojas dela; loja sem
empresa responde 409; nao membros recebem 404. **Qualquer membro da loja consulta; somente OWNER e MANAGER
cadastram e editam** (STAFF recebe 403 nas escritas). Escritas exigem CSRF e aceitam reenvio seguro por
`requestId`; edicoes usam `version` (409 em conflito). Nao ha exclusao.

| Metodo | Rota | Contrato |
| --- | --- | --- |
| GET | `/api/stores/{storeId}/suppliers?q=&page=&size=` | Busca por nome, CNPJ/CPF (prefixo) ou telefone |
| GET | `/api/stores/{storeId}/suppliers/{id}` | Consulta |
| POST | `/api/stores/{storeId}/suppliers` | `{"requestId","name", ...}`; `document` so CNPJ/CPF valido; um por empresa (409) |
| POST | `/api/stores/{storeId}/suppliers/{id}` | `{"version","name","active", ...}` |
| GET | `/api/stores/{storeId}/product-groups` | Todos os grupos da empresa, cada um com seus `subgroups` |
| POST | `/api/stores/{storeId}/product-groups` | `{"requestId","name","ncm","commission","assemblyCommission","assemblyDiscount","markup","pautaDiscount","flexibleDiscount"}` |
| POST | `/api/stores/{storeId}/product-groups/{groupId}` | Idem com `version` |
| POST | `/api/stores/{storeId}/product-groups/{groupId}/subgroups` | `{"requestId","name","markup","margin","pautaDiscount","flexibleDiscount"}` |
| POST | `/api/stores/{storeId}/product-groups/{groupId}/subgroups/{id}` | Idem com `version` |

Nome do grupo e unico por empresa (sem diferenciar caixa; 409). Percentuais: comissoes e descontos 0..100,
markup e margem 0..1000, ate duas casas; ausente vale 0. Comissoes e descontos sao guardados para o futuro modulo
de vendas e **ainda nao tem efeito**. `GET .../products` e `.../products/{id}` passam a trazer `groupId`, `groupName`,
`subgroupId` e `subgroupName` (somente leitura; ainda nao ha como classificar um produto novo pela API).
`legacy_codes` guarda os codigos do sistema antigo de fornecedores, grupos e subgrupos (V11).

## Etapa 2 - catalogo por loja

O modulo `catalog` mantem API, aplicacao, dominio e infraestrutura JDBC separados.
Usa a autorizacao compartilhada de `stores`, sem acessar o repositorio de usuarios
diretamente nem copiar papeis para a sessao. Todos os membros podem consultar;
somente OWNER e MANAGER podem cadastrar produtos.

| Metodo | Rota | Acesso |
| --- | --- | --- |
| GET | `/api/stores/{storeId}/products?page=0&size=20` | Membro; size de 1 a 100 |
| GET | `/api/stores/{storeId}/products/{productId}` | Membro; produto deve pertencer a loja indicada |
| POST | `/api/stores/{storeId}/products` | OWNER ou MANAGER + CSRF; retorna 201 com Location |

**Busca** (`?q=`, V31): feita no banco, sobre **todos** os produtos da loja (nunca so a pagina atual). Cada palavra digitada
precisa aparecer no nome ou no SKU, **sem diferenciar acentos nem maiusculas e em qualquer ordem**
("armario roupeiro" acha "Roupeiro Armário"). A ordem do resultado e: SKU exato, SKU que comeca com o texto, nome.
Usa `pg_trgm` + `unaccent` (funcao `search_text()`) com indices GIN em nome e SKU. Maximo de 8 palavras e 100 caracteres.

Exemplo de cadastro (preco decimal em texto e aceito para evitar conversao
para ponto flutuante no navegador):

```json
{
  "name": "Camiseta",
  "sku": "CAM-001",
  "description": "Camiseta de algodao",
  "price": "19.90"
}
```

- Nome de 2 a 120 caracteres; descricao opcional de ate 2000.
- SKU de ate 64 caracteres: letras ASCII, numeros, ponto, hifen e sublinhado,
  comecando por letra ou numero. Espacos externos sao removidos e o SKU e
  convertido para maiusculas. A unicidade e por loja, inclusive sob concorrencia;
  duplicacao retorna 409. O mesmo SKU pode existir em lojas diferentes.
- Preco entre 0 e 9999999999.99, com ate duas casas decimais, sem arredondamento.
  Java usa BigDecimal e PostgreSQL NUMERIC(12,2); moeda fixa BRL.
- A resposta inclui `id`, `storeId`, `name`, `sku`, `description`, `price`,
  `currency` e `createdAt`. Listagens usam `{content, page, size, hasNext}`,
  ordenadas por criacao e ID, sempre filtradas por loja.
- Sem vinculo retorna 404; STAFF tentando cadastrar recebe 403. As permissoes
  sao consultadas novamente a cada operacao.

A migracao V2 adiciona apenas `catalog_products` e seus indices, sem alterar
lojas, vinculos ou dados MongoDB. Ainda nao ha edicao/exclusao de produtos,
imagens, vitrine publica ou checkout.

## Etapa 3 - estoque por produto e loja

O modulo `inventory` separa API, aplicacao, dominio e infraestrutura JDBC.
O catalogo valida a existencia do produto na loja; `StoreAuthorization` consulta
o papel atual. OWNER e MANAGER registram entradas/saidas; STAFF so consulta.
Saldo inicial zero, inclusive para produtos existentes: quantidade fisica
deve ser registrada por uma entrada explicita, nunca presumida pela migracao.

Prefixo das rotas: `/api/stores/{storeId}/products/{productId}/stock`.

| Metodo | Sufixo | Contrato |
| --- | --- | --- |
| GET | nenhum | `{storeId, productId, quantity, version}` |
| GET | `/movements?page=0&size=20` | Historico `{content, page, size, hasNext}`, size de 1 a 100 |
| POST | `/movements` | OWNER/MANAGER + CSRF; operacao idempotente, retorna 200 |

Exemplo de entrada (gere um novo UUID por operacao intencional):

```json
{
  "requestId": "563422af-7713-448d-b21e-90694c984d12",
  "type": "IN",
  "quantity": "10",
  "reason": "Recebimento inicial conferido"
}
```

`type` aceita IN ou OUT. Quantidade inteira de 1 a 2147483647; saldo entre
0 e 2147483647. Motivo obrigatorio, de 2 a 500 caracteres apos trim.
Fracoes sao rejeitadas sem truncamento. Saida sem saldo e entrada acima do
limite retornam 409; nada e gravado parcialmente.

A resposta de movimentacao inclui `id` (requestId), `storeId`, `productId`,
`sequence`, `type`, `quantity`, `balanceAfter`, `reason`, `userId` resolvido pela
sessao e `createdAt` UTC. O historico e ordenado por sequencia decrescente,
sem depender da precisao do relogio; guarda responsavel e motivo imutaveis.
Paginacao por offset nao e um snapshot: novas movimentacoes podem deslocar paginas.

- Repetir requestId + mesmos dados + mesmo usuario, no mesmo produto/loja,
  devolve a movimentacao original sem alterar saldo, mesmo apos outras operacoes.
  Reutilizar o identificador com dados ou responsavel diferentes retorna 409.
  Permissao e sessao continuam sendo verificadas em reenvios.
- Uma transacao PostgreSQL bloqueia a linha de saldo por produto, verifica
  idempotencia, altera saldo e insere historico. Entradas iniciais concorrentes
  tambem sao serializadas. Falha no historico desfaz a alteracao do saldo.
- Chaves estrangeiras compostas impedem associar saldo/movimentacao a produto
  de outra loja. Leituras e escritas sempre usam storeId + productId.
- Nao existem edicao/exclusao de movimentacoes, ajuste direto de saldo,
  reservas ou transferencias entre lojas. A etapa 4 baixa estoque ao confirmar
  um pedido interno, nao ao receber pagamento.
  Correcao manual exige outra entrada/saida com motivo explicito.

## Etapa 4 - pedidos internos

O modulo `orders` organiza API, aplicacao, dominio e infraestrutura JDBC.
Ele usa os servicos de catalogo e estoque, sem acessar suas tabelas diretamente.
OWNER/MANAGER criam, confirmam e cancelam; todos os membros consultam. Nao e checkout:
sem pagamento, frete ou dados de cliente. Cancelamento integral esta na etapa 5.

| Metodo | Rota | Contrato |
| --- | --- | --- |
| POST | `/api/stores/{storeId}/orders` | Cria rascunho idempotente, 200, requer CSRF |
| GET | `/api/stores/{storeId}/orders?page=0&size=20` | Resumos paginados, size de 1 a 100, mais recentes primeiro |
| GET | `/api/stores/{storeId}/orders/{orderId}` | Resumo + itens, somente dentro da loja indicada |
| POST | `/api/stores/{storeId}/orders/{orderId}/confirm` | Confirma e baixa estoque atomicamente, 200, requer CSRF |
| POST | `/api/stores/{storeId}/orders/{orderId}/cancel` | Cancela integralmente com motivo, 200, requer CSRF; detalhes na etapa 5 |

Exemplo de criacao (requestId UUID gerado para este pedido):

```json
{
  "requestId": "fb26b679-8bab-479b-8718-8acb4f6f0500",
  "items": [
    {
      "productId": "a9e90980-c821-43ed-9432-a78b7804b12c",
      "quantity": "2"
    }
  ]
}
```

De 1 a 50 produtos distintos da loja, quantidade inteira de 1 a 2147483647.
Produtos repetidos/fracoes sao rejeitados, nao somados/arredondados.
O cliente nao define precos, total, moeda ou responsavel. Estes valores sao
resolvidos pelo backend; campos extras de preco nao substituem o catalogo.

A resposta de detalhe/criacao/confirmacao/cancelamento e `{summary, items}`. `summary` inclui
`id` (requestId), `storeId`, `status` DRAFT/CONFIRMED/CANCELLED, `currency` BRL, `total`,
`createdBy`, `createdAt`, `confirmedBy` e `confirmedAt` (nulos antes da confirmacao).
Na etapa 5, inclui tambem `cancelledBy`, `cancelledAt` e `cancellationReason`,
nulos antes do cancelamento.
Cada item inclui `productId`, `productName`, `sku`, `quantity`, `unitPrice` e
`lineTotal`. Valores monetarios de pedidos sao **strings decimais com duas casas**,
para preservar exatidao tambem no JSON/navegador; Java usa BigDecimal, PostgreSQL
NUMERIC(12,2) para preco e NUMERIC(24,2) para subtotais/total. O limite de itens
e quantidades cabe nessa precisao. Listagens retornam apenas resumos em
`{content, page, size, hasNext}`.

- Criar rascunho copia nome, SKU e preco atual do catalogo. Esses snapshots nao
  mudam se o catalogo for alterado depois, inclusive na confirmacao. Rascunho
  salvo nao e editavel e nao reserva nem baixa estoque.
- Repetir requestId + mesmos produtos/quantidades (ordem irrelevante) + mesmo
  criador retorna o pedido existente, mesmo ja confirmado/cancelado, sem recalcular preco.
  Dados ou criador diferentes com o mesmo ID na mesma loja retornam 409.
- Confirmar bloqueia o pedido e processa produtos em ordem canonica de UUID,
  na mesma transacao das saidas e historico. Falta de saldo em qualquer item
  retorna 409 e desfaz todas as saidas; o pedido continua DRAFT para nova tentativa.
- Confirmacoes concorrentes/repetidas devolvem o mesmo pedido CONFIRMED sem
  nova baixa. Pedidos concorrentes respeitam o saldo disponivel. Cada saida
  registra o confirmador e motivo `Confirmacao do pedido {orderId}`.
- Autorizacao e consultada em cada chamada, inclusive reenvios. Outro membro
  OWNER/MANAGER pode confirmar um rascunho da mesma loja; createdBy e confirmedBy
  preservam os dois responsaveis. Sem vinculo ou ID de outra loja retorna 404.
- Nao interprete CONFIRMED como pago, entregue, faturado ou nota fiscal.
  Cancelamento nao representa reembolso financeiro.

## Etapa 5 - cancelamento integral de pedidos

POST `/api/stores/{storeId}/orders/{orderId}/cancel` recebe
`{"reason":"Pedido duplicado"}`. Exige sessao, CSRF e papel OWNER/MANAGER atual
na loja; STAFF consulta a situacao e auditoria. Sem vinculo ou pedido de outra
loja retorna 404. O motivo e obrigatorio, tem de 2 a 500 caracteres apos remover
espacos das extremidades, e fica preservado com ID do responsavel e instante.

- DRAFT -> CANCELLED: nao movimenta estoque, mesmo que nao haja saldo.
- CONFIRMED -> CANCELLED: devolve exatamente as quantidades baixadas, com uma
  entrada por item e motivo `Cancelamento do pedido {orderId}` no historico.
  Confirmador/data anteriores, criador, itens, precos e total nao sao alterados.
- O pedido e bloqueado primeiro, depois os saldos na mesma ordem canonica da
  confirmacao. Estorno, historico e estado sao uma unica transacao PostgreSQL.
  Se qualquer saldo exceder 2147483647, retorna 409 e desfaz **todos** os
  estornos; o pedido continua CONFIRMED. Resolva o saldo com uma movimentacao
  justificada antes de repetir; nao altere saldos diretamente por SQL.
- Repetir cancelamento com o mesmo motivo normalizado retorna 200 e a auditoria
  original, sem nova entrada, mesmo por outro OWNER/MANAGER autorizado.
  Motivo diferente apos cancelamento retorna 409, sem sobrescrever o original.
  Reenvios continuam verificando sessao, CSRF e permissao.
- Cancelamento e definitivo: nao ha reabertura, edicao do motivo ou cancelamento
  parcial. Confirmar CANCELLED retorna 409. Disputa entre confirmar e cancelar
  e serializada: ou cancela o rascunho, ou confirma e depois estorna.
- Nao representa devolucao fisica de mercadoria, reembolso, nota fiscal ou
  operacao de gateway. Estes fluxos ainda precisam de regras proprias.

## Etapa 6 - produto completo (edicao, custo e dados fiscais)

Migracao V13. Prepara o catalogo para a venda de balcao (Etapa 7).

- POST `/api/stores/{storeId}/products/{productId}` edita nome, descricao, preco,
  custo, NCM, CFOP, grupo e subgrupo. Exige sessao, CSRF, OWNER/MANAGER e a
  `version` lida; versao divergente retorna 409 sem gravar. SKU e loja sao imutaveis.
- Cadastro (POST `/products`) aceita os mesmos campos opcionais.
- NCM: 8 digitos (pontos aceitos e removidos). CFOP: 4 digitos iniciando de 1 a 7.
  Custo: 0 a 9999999999,99 com ate 2 casas. Grupo/subgrupo precisam ser da empresa
  da loja e o subgrupo do grupo informado (400 caso contrario).
- **Custo e visivel apenas para OWNER/MANAGER**; STAFF recebe `cost: null`.
- Toda mudanca de preco ou custo grava `catalog_price_changes` (valores antigo e
  novo, responsavel e instante) na mesma transacao. GET
  `/products/{productId}/price-history` lista as 50 ultimas (OWNER/MANAGER).
- Pedidos ja confirmados nao mudam: guardam copia de nome e preco.
- Legado: `tools/legacy-import/murimel_products_fiscal.py` preenche custo e NCM
  dos produtos importados sem sobrescrever edicoes feitas no sistema novo.

## Etapa 7 - venda de balcao (cliente, vendedor, frete e desconto)

Migracao V14. O pedido passa a representar a venda de balcao; continua **sem pagamento, caixa ou fiscal**.

- POST `/api/stores/{storeId}/orders` aceita, alem de `requestId` e `items`: `customerId` (cliente da empresa da
  loja), `salespersonId` (vendedor **ativo** da loja) e `freight` (reais, ate 2 casas). Todos opcionais: sem cliente
  e consumidor final. Cada item aceita `discount` em reais sobre a linha inteira (de 0 ate o valor da linha).
- `total` = soma das linhas (ja com desconto) + frete. O servidor calcula tudo; precos vem do catalogo.
- Cada linha congela `unitCost` (custo do produto no momento) para calcular margem depois. **So OWNER/MANAGER veem o
  custo**; STAFF recebe `unitCost: null`.
- Reenvio com o mesmo `requestId` retorna o mesmo pedido; mudar cliente, vendedor, frete, descontos ou itens
  retorna 409. Cliente de outra empresa, vendedor de outra loja/inativo, frete ou desconto invalidos retornam 400.
- Confirmacao e cancelamento nao mudam (baixa/estorno de estoque atomicos).
- Ainda fora: loja de saida por item (estoque em outra loja), pagamentos, entrega/montagem, comissao e fiscal.

## Etapa 8 - pagamentos e contas a receber

Migracao V15. Carne e cheque proprios da loja viram **contas a receber** controladas pelo sistema.

- **Formas de pagamento** sao da empresa (`/api/stores/{storeId}/payment-methods`): qualquer membro lista; OWNER/MANAGER
  cadastram (`requestId` idempotente) e editam/inativam com `version`. Tipos: `IMMEDIATE` (a vista, PIX, debito),
  `CARD` (maquininha), `FINANCER` (financeira externa: guarda proposta/autorizacao) e `RECEIVABLE` (carne/cheque
  proprio, gera contas a receber). A vista aceita 1 parcela; demais de 1 a 60.
- **Pagamentos do pedido**: POST `/orders/{orderId}/payments` com `{"payments":[{methodId, amount, installments,
  firstDueDate, proposal, authorizationCode}]}` **substitui** todos os pagamentos do rascunho (lista vazia limpa);
  a soma nao pode exceder o total. `RECEIVABLE` exige cliente no pedido e `firstDueDate`. GET lista.
- **Confirmar** o pedido valida que a soma dos pagamentos **fecha com o total** (senao 409, sem baixar estoque) e gera
  uma parcela por mes a partir do primeiro vencimento; os centavos que sobram ficam nas primeiras parcelas. Pedido sem
  nenhum pagamento registrado continua podendo ser confirmado (o recebimento simplesmente nao e controlado).
- **Contas a receber**: GET `/receivables` (situacao, cliente, pedido, vencimento) para qualquer membro; POST
  `/receivables/{id}/pay` com `{version, paidAmount?}` da baixa (OWNER/MANAGER). Repetir a baixa com o mesmo valor
  retorna 200; outro valor ou parcela cancelada retorna 409.
- **Cancelar** o pedido cancela as parcelas em aberto; se **alguma ja foi recebida**, o cancelamento e recusado (409)
  e nada muda (estoque inclusive) ate o estorno ser resolvido com o cliente.
- Legado: `tools/legacy-import/murimel_payments.py` carrega as 23 modalidades; o tipo e inferido pelo nome e deve ser
  revisado em `relatorio_formas_pagamento.md`. Ainda sem tela de cadastro de formas (use a API).
- Ainda fora: recebimento parcial, juros/multa automaticos, cheque devolvido, caixa e fiscal.

- **Forma padrao** (V29): uma forma ativa da empresa pode ser a padrao (`POST /payment-methods/{id}/default` com `{"value": true|false}`,
  OWNER/MANAGER). Ela vem escolhida na primeira linha de pagamento da venda; sem padrao, a linha comeca sem forma. Inativar a forma limpa o padrao.

## Etapa 9 - entregas e montagem

Migracao V16. Entrega e montagem de pedidos **confirmados**.

- **Montadores** sao da empresa (`/api/stores/{storeId}/assemblers`): qualquer membro lista; OWNER/MANAGER cadastram
  (`requestId` idempotente) e editam/inativam com `version`.
- **Agendar**: POST `/orders/{orderId}/delivery` com `scheduledDate` (obrigatoria), `addressId` (endereco de entrega do
  cliente; ausente usa o endereco principal do cliente, se houver; pedido sem cliente = retirada, sem endereco) e `notes`.
  Montagem **nao** e mais informada aqui (veja Servicos). So pedido confirmado; segunda entrega do mesmo pedido retorna 409.
  O endereco e **copiado** no agendamento: mudar o cadastro do cliente depois nao altera a entrega.
- **Alterar** (`/delivery/update`, exige `version`) so enquanto agendada. **Baixar** (`/delivery/deliver`) exige `version`;
  repetir retorna 200. A resposta traz `assemblyStatus` (`NONE`, `PENDING`, `DONE`), `assemblyDate`, `assemblerName`,
  `servicesTotal` e `servicesDone`, **derivados dos servicos da venda**; nao ha mais `/delivery/assemble`.
- GET `/deliveries` lista por situacao (`SCHEDULED`, `DELIVERED`, `CANCELLED`) e data; qualquer membro consulta, so
  OWNER/MANAGER agendam e dao baixa.
- **Cancelar o pedido** cancela a entrega agendada; se a entrega **ja foi realizada**, o cancelamento e recusado (409) e
  nada muda ate a devolucao da mercadoria ser resolvida.
- Legado: `tools/legacy-import/murimel_assemblers.py` carrega os montadores (sem a senha do legado). Ainda sem tela de
  cadastro de montadores (use a API ou a carga). Fora: rota/frete por entrega e agenda por montador.

## Etapa 10 - comissao e relatorios

Migracao V17. Relatorios de vendas e comissao de vendedores.

- **Comissao**: taxa da **loja para o grupo** (`store_group_commissions`), senao a taxa do **grupo** (`product_groups.commission`),
  senao 0; produto sem grupo = 0. Incide sobre o valor da linha **ja com desconto** (sem frete). Ao **confirmar** o pedido,
  taxa e valor sao **congelados** por linha: mudar a taxa depois nao altera vendas ja confirmadas. Vendas anteriores a V17
  ficam sem comissao calculada. Cancelar o pedido o tira dos relatorios (so entram pedidos `CONFIRMED`).
- **Taxas**: GET `/commission-rates` (grupo, taxa do grupo, taxa da loja, efetiva); POST `/commission-rates/{groupId}` com
  `{"commission": 3.5}` define a da loja (0 a 100, ate 2 casas) e `null` volta a usar a do grupo. OWNER/MANAGER.
- **Relatorios** (GET, `from` e `to` AAAA-MM-DD inclusivos, ate 366 dias, dias no fuso de Brasilia; valores como texto):
  `/reports/by-day` (pedidos, itens, descontos, frete, total, custo, margem, comissao; `linesWithoutCost > 0` avisa que a
  margem esta superestimada), `/reports/by-salesperson` (inclui "sem vendedor"), `/reports/payments` (total por forma de
  pagamento) e `/reports/by-store` (todas as lojas da empresa; **somente OWNER**). Os demais: OWNER/MANAGER; STAFF recebe 403.
- **Comissao detalhada e resumida** (equivalentes a Comissao Detalhada e Resumida do legado): `/reports/commission-detail` (uma linha por
  item vendido: venda, data, vendedor, cliente, produto, quantidade, valor, total, taxa, comissao e MK; ate 3000 itens) e
  `/reports/commission-by-group` (por grupo: itens, quantidade, total, custo, MK e comissao), ambos com `salespersonId` opcional.
  A base e o valor da linha **com desconto e sem frete**; MK = valor sobre o custo, em %, calculado so com itens que tem custo.
  No dump do legado `easy_itens.desconto` e sempre 0 (o desconto ja vem no `preco`), entao essa e a mesma base do legado.
- Legado: o dump atual traz `comissao_loja` **vazia**; as taxas por grupo ja foram importadas com os grupos. Taxas proprias
  de uma loja sao definidas pela tela **Relatorios > Taxas de comissao**.
- Fora: pagamento da comissao, comissao de montagem, metas e relatorio de contas a receber por periodo.

## Etapa 11 - loja de saida por item

Migracao V18. A venda e de uma loja, mas o estoque de cada item pode sair de **outra loja da mesma empresa** (ex.: deposito).

- No POST `/orders`, cada item aceita `exitStoreId`. Ausente ou igual a propria loja = comportamento anterior. Preco, desconto,
  custo e comissao seguem a **loja que vende**; so a baixa de estoque muda de loja.
- O produto de saida e o de **mesmo SKU** na loja de saida (o catalogo e por loja). Loja de outra empresa, inexistente ou sem
  o SKU retorna 400 na criacao do rascunho; o produto e a loja ficam gravados na linha.
- **Confirmar** baixa o saldo da loja de saida e **cancelar** devolve a ela, tudo na mesma transacao: se qualquer item nao tiver
  saldo (na propria loja ou no deposito), retorna 409 e nada e baixado. O historico da loja de saida registra o motivo com o
  pedido e a loja da venda. O saldo da loja que vende nao muda para itens que saem de outra loja.
- Permissao: quem cria/confirma o pedido e OWNER/MANAGER da loja **que vende**; nao precisa de vinculo com a loja de saida (a
  regra e "qualquer loja da mesma empresa"). Os locks de saldo seguem a ordem (loja de saida, produto) para evitar deadlock.
- Fora: transferencia entre lojas, reserva de saldo e saldo de outra loja na tela do catalogo (so o erro 409 informa a falta).

## Despesas diarias e recibos ao cliente (equivalentes do legado)

Migracao V26. Substituem os modulos "Despesas Diarias" (`gastos`) e "Recibo ao Cliente" (`recibo`) do legado Murimel.

- **Despesas diarias** (`/api/stores/{storeId}/daily-expenses`, somente OWNER/MANAGER): `GET ?date=` devolve as despesas do dia e o
  total das ativas; `POST` lanca uma despesa (`requestId` idempotente, data nao futura, valor com ate 2 casas); `POST /{id}/cancel`
  (com `version`) cancela mantendo o registro e quem cancelou. O legado regravava o dia inteiro; aqui cada lancamento e auditavel.
- **Recibos** (`/api/stores/{storeId}/customer-receipts`): qualquer membro emite e consulta; so OWNER/MANAGER cancelam. O numero e
  **sequencial por loja** (o legado numerava por cliente, o que repetia numeros). Tem ate 4 linhas de descricao (70 caracteres),
  tipo de entrega `NORMAL`/`ENCOMENDA`, pagamento `CREDITO`/`DEBITO`/`DINHEIRO`/`CARNE`/`OUTROS` e ate 30 produtos (codigo opcional,
  descricao, quantidade). `GET` lista sem itens (busca por nome do cliente ou numero); `GET /{id}` traz o recibo completo para
  impressao. Recibo cancelado continua consultavel. O cliente e o da empresa da loja.
- Fora: historico do legado (7662 recibos e 875 despesas ainda nao foram importados), vinculo do recibo com venda/entrega e relatorio de despesas por periodo.

## Servicos (montagem, instalacao...)

Migracao V28. Servicos vendidos junto com produtos; **Montagem** e o primeiro tipo, como no legado. O nome generico
"servicos" permite outros tipos (instalacao, medicao...). Frete continua separado (no legado "TOTAL SERV." era o frete).

- **Tipos** (`/service-types`, da empresa): qualquer membro lista (Montagem existe por padrao); OWNER/MANAGER criam,
  renomeiam e ativam/inativam (`version`).
- **Regra por grupo** (`/service-types/{id}/rates/{groupId}`), igual ao legado: `discount` (easy_grupo.descmontagem) e
  `commission` (easy_grupo.comissao_montagem). Base do prestador = **preco de tabela da linha x quantidade x (1 - desconto%)**;
  comissao = base x comissao%. Ex.: 1.000 x 2, desconto 32%, comissao 6,5% -> base 1.360,00, comissao 88,40.
- **Produtos que exigem o servico** (`/service-types/{id}/products`): marca por loja; vale para vendas confirmadas depois.
- **Trabalhos** (`/services`): ao **confirmar** a venda nasce um trabalho `OPEN` por linha e tipo; ao **cancelar** a venda os
  abertos sao cancelados, e a venda com servico **concluido** nao cancela (409). OWNER/MANAGER agendam ou trocam o prestador
  (`/assign`, so em aberto), concluem (`/complete`, exige prestador; repetir devolve o mesmo resultado) e cancelam, sempre com
  `version`. A comissao e calculada **na conclusao** (como a baixa do legado) e congelada: mudar a regra depois nao a altera.
- **Prestadores** sao os montadores da empresa (`/assemblers`); a tela de Servicos cadastra e inativa.
- **Relatorio** `/services/report?from&to[&typeId&providerId]`: servicos concluidos no periodo (equivale a Montagem Geral e
  Individual), ate 3000 linhas; so OWNER/MANAGER.
- Legado: `tools/legacy-import/murimel_services.py` carrega as regras por grupo e os produtos com montagem (1731 no legado).
  Fora: montagens do historico (4517, 1397 em aberto).
- **Unificacao com Entregas** (V30): a montagem existe somente como servico. A entrega guarda so a logistica e mostra a
  situacao derivada dos servicos da venda. A V30 converteu as montagens que estavam nas entregas em servicos (concluidas
  com a comissao pela regra do grupo; sem montador conhecido ficam com o prestador inativo "Nao informado (migracao)").
  `GET /orders/{orderId}/services` lista os servicos da venda; `POST /orders/{orderId}/services` (`productId`,
  `serviceTypeId`; OWNER/MANAGER; venda confirmada) inclui um servico numa linha mesmo sem o produto estar marcado
  (409 se ja existir; reabre um cancelado). **Concluir** servico de venda com entrega ainda **agendada** retorna 409:
  baixe a entrega primeiro (venda sem entrega, como retirada no balcao, conclui normalmente).

## Executar localmente

Requisitos: JDK 21, PostgreSQL 17, MongoDB e Gradle Wrapper (incluido).
Para subir bancos locais isolados com Docker Compose:

```bash
cp .env.example .env
# Preencha PGPASSWORD com uma senha local exclusiva antes de continuar.
set -a
. ./.env
set +a
docker compose up -d --wait
export JAVA_HOME=/caminho/do/jdk-21
./gradlew bootRun --args='--spring.profiles.active=local'
```

O Spring nao carrega `.env` automaticamente; exporte as variaveis como acima.
As portas locais dos bancos sao 55432 e 27018, publicadas somente em loopback.
Se ja estiverem ocupadas, ajuste o Compose e as URLs locais. `docker compose stop`
para os servicos sem apagar os volumes. Nao use estes bancos para producao.

API na porta 8081. O perfil `local` permite cookies em HTTP somente para
desenvolvimento. Fora desse perfil, cookies exigem HTTPS.
Nao ha usuario ou senha padrao; crie uma conta pelo frontend.

## Configuracao

| Variavel | Padrao | Finalidade |
| --- | --- | --- |
| `MONGODB_URI` | `mongodb://localhost:27017/business_portal` | MongoDB; producao deve usar autenticacao, TLS e usuario de menor privilegio |
| `PORT` | `8081` | Porta HTTP |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Origens exatas separadas por virgula; nunca curinga |
| `SESSION_COOKIE_SECURE` | `true` | Exigir HTTPS no cookie |
| `JDBC_DATABASE_URL` | obrigatoria | URL JDBC PostgreSQL, por exemplo `jdbc:postgresql://host:5432/database` |
| `PGUSER` / `PGPASSWORD` | obrigatorias | Credenciais PostgreSQL; configuradas na hospedagem |
| `DB_POOL_SIZE` | `5` | Maximo de conexoes por replica; dimensionar com o limite do banco |
| `API_DOCS_ENABLED` | `false` | Habilita OpenAPI e Swagger UI autenticados |
| `RESEND_API_KEY` | vazia | Chave do Resend para enviar e-mails; vazia = nao envia (apenas registra um aviso) |
| `MAIL_FROM` | `Nexo <nao-responder@mail.nexovarejo.space>` | Remetente; o dominio precisa estar verificado no Resend |
| `APP_PUBLIC_URL` | `http://localhost:5173` | Endereco publico do front-end, usado nos links dos e-mails |

Nunca versione credenciais. Use o gerenciador de segredos da hospedagem.
O usuario MongoDB precisa criar indices nas colecoes `users` e `sessions`.
Um banco indisponivel ou indice invalido impede a inicializacao.
Flyway aplica `src/main/resources/db/migration` na inicializacao e valida
checksums. Nao edite uma migracao ja aplicada: crie a proxima versao.
Nao habilite baseline automatico em banco com tabelas preexistentes.

## Implantar a fundacao no Railway

1. Use primeiro um ambiente de homologacao, com copias/contas de teste e sem
   apontar testes automatizados para o MongoDB de producao. Preserve a configuracao
   de MongoDB existente e faca backup antes de alterar o ambiente de producao.
2. Adicione um servico PostgreSQL. No servico Java, referencie as variaveis
   desse servico, substituindo `Postgres` pelo nome real:

   ```text
   JDBC_DATABASE_URL=jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}
   PGUSER=${{Postgres.PGUSER}}
   PGPASSWORD=${{Postgres.PGPASSWORD}}
   API_DOCS_ENABLED=true
   ```

   Use a rede privada para o banco. `DATABASE_URL=postgresql://...` nao e uma
   URL JDBC e nao substitui `JDBC_DATABASE_URL`. Nunca copie credenciais para Git.
3. Mantenha `MONGODB_URI`, `SESSION_COOKIE_SECURE=true` e
   `CORS_ALLOWED_ORIGINS=https://frontend-production-e620.up.railway.app`
   no backend. Nao ative o perfil `local` no Railway.
4. Implante o backend somente depois de configurar PostgreSQL. Esta versao
   exige os dois bancos; falha de conexao/migracao impede um deploy saudavel.
   Confira no log a migracao `V1__create_stores_and_memberships.sql`.
5. `railway.json` usa `GET /api/health` como healthcheck; deve retornar
   `{"status":"UP"}`. O healthcheck verifica os bancos, sem expor detalhes.
6. Nao e necessario reimplantar o frontend: Swagger e seus recursos usam o
   proxy `/api/` existente. A interface de lojas ainda nao foi adicionada:
   a validacao desta entrega e pela API/Swagger.
7. Execute o roteiro abaixo. Desabilite `API_DOCS_ENABLED` ao encerrar a
   homologacao se a documentacao nao precisar ficar disponivel.

As mudancas SQL sao aditivas e nao tocam o MongoDB. Para rollback, reimplante
as versoes anteriores da aplicacao, preservando as tabelas novas; nao execute
`flyway clean` nem apague volumes/bancos. Planeje separadamente qualquer
rollback de esquema futuro.

### Implantar o catalogo no Railway

Com a etapa 1 validada, nao crie outro banco nem altere as credenciais existentes.
Faca backup e publique primeiro o backend. Confirme a aplicacao da migracao
`V2__create_catalog_products.sql`, a preservacao das lojas/vinculos e
`GET /api/health` com status UP. As rotas antigas continuam compativeis.
Somente depois publique o frontend com o seletor e o catalogo. Nao sao
necessarias novas variaveis de ambiente ou mudancas no proxy `/api/`.

Validacao manual, usando contas e produtos de teste autorizados:

1. Entre pelo frontend, selecione a loja existente e cadastre um produto como
   OWNER. Confira o preco de R$ 0,10 e outro de R$ 19,90, inclusive apos reload.
2. Repita o SKU na mesma loja (409, sem apagar o formulario). Em outra loja,
   o mesmo SKU deve ser permitido, sem compartilhar produtos.
3. Use uma conta MANAGER para cadastrar na loja autorizada; como STAFF, a
   mesma conta so deve visualizar. Tentar POST pelo Swagger deve retornar 403.
4. Troque entre lojas e paginas; nao devem aparecer produtos da loja anterior.
   Uma conta sem vinculo recebe 404 mesmo conhecendo os IDs de loja/produto.
5. Confirme logout/login entre contas e sessao existentes.

Se necessario, reimplante primeiro o frontend anterior e depois o backend
anterior, mantendo as tabelas V2 e o historico Flyway; nao execute limpeza SQL.
Valide esta etapa antes de iniciar estoque.

### Implantar o estoque no Railway

Preserve os bancos e variaveis existentes; faca backup. Publique primeiro o
backend, confirme `V3__create_inventory.sql` e healthcheck UP. A migracao cria
saldos/historico e adiciona uma restricao unica ao catalogo para a FK composta;
nao altera precos, SKUs, produtos, lojas ou dados MongoDB. O indice adicional
exige uma janela planejada se o catalogo crescer muito. Depois publique o frontend.
Nao ha novas dependencias, variaveis ou portas.

Roteiro de aceite com produto de teste autorizado:

1. Abra **Estoque** no produto existente; confira saldo zero e historico vazio.
2. Registre entrada de 10 unidades, depois saida de 3: saldo esperado 7.
   Confira motivo, responsavel, datas e persistencia apos recarregar.
3. Tente saida de 8: deve retornar erro sem mudar saldo/historico.
4. No Swagger, repita exatamente o mesmo requestId e corpo de uma entrada:
   saldo nao deve aumentar novamente. Modifique a quantidade mantendo requestId:
   deve retornar 409. Use novo UUID somente para uma nova operacao.
5. Confira leitura como STAFF, bloqueio de POST (403), isolamento entre lojas
   e preservacao de login e catalogo.

Rollback: primeiro frontend anterior e depois backend anterior, preservando V3
e historico; nunca apague saldos ou execute `flyway clean`. Enquanto o backend
anterior estiver em uso, nenhuma nova movimentacao deve ser registrada.
Pedidos so iniciam depois da validacao desta etapa no Railway.

### Implantar os pedidos no Railway

Com catalogo/estoque validados, faca backup e publique primeiro o backend.
Confirme `V4__create_internal_orders.sql` e healthcheck UP. V4 adiciona apenas
pedidos/itens, suas restricoes e indices, sem atualizar saldos, produtos ou
historico existente. Depois publique o frontend. Sem novas dependencias,
variaveis ou portas.

Aceite usando somente loja/produtos de teste autorizados:

1. Confira saldo e preco do produto; adicione-o ao pedido pelo catalogo.
   Salve o rascunho, confira itens e total calculados pelo servidor.
2. Confirme que salvar nao muda saldo. Confirme o pedido com quantidade 2
   e confira saida de 2 no estoque e historico com o ID do pedido.
3. Repita a confirmacao pelo Swagger: saldo/historico nao podem mudar.
   Confira pedido e valores apos reload e nova sessao.
4. Crie pedido com dois produtos, um sem saldo. A confirmacao deve falhar
   sem baixa parcial; depois de entrada de teste, confirme o mesmo pedido.
5. Confira STAFF somente consulta; POST retorna 403. Outra loja nao acessa
   o pedido. Revalide catalogo, entradas/saidas manuais e login.

Rollback: frontend anterior primeiro, backend anterior depois, preservando V4,
pedidos e historico. Nao desfaça saidas SQL manualmente nem apague dados.
No backend anterior os pedidos nao estarao disponiveis, mas as baixas ja
confirmadas permanecem. Nao opere vendas enquanto estiver nesse rollback.

### Implantar o cancelamento no Railway

Com a etapa 4 validada, faca backup e publique primeiro o backend.
Confirme `V5__cancel_internal_orders.sql`, healthcheck UP e preservacao dos
pedidos antigos antes de publicar o frontend. V5 adiciona campos de auditoria
e expande as restricoes para CANCELLED, sem alterar itens, precos, saldos ou
historico existentes. Nao exige novas variaveis ou dependencias.

Aceite com produtos/pedidos de teste autorizados:

1. Cancele um rascunho com motivo: saldo/historico devem permanecer iguais.
2. Confirme outro pedido com quantidade 2, depois cancele: saldo deve voltar
   ao anterior e o historico deve registrar entrada de 2 com o ID do pedido.
   Confira motivo, cancelador, confirmador anterior e persistencia apos reload.
3. Repita o POST de cancelamento pelo Swagger com o mesmo motivo: nenhum
   estorno adicional. Motivo diferente e tentativa de confirmar CANCELLED
   retornam 409, sem alteracao de dados.
4. Confira motivo vazio/espacos (400), sem CSRF (403), STAFF (403), outra loja
   (404), e preservacao das consultas de pedidos, catalogo e login.
5. A devolucao deve ser integral. O cenario de estouro do limite e a disputa
   concorrente sao cobertos com PostgreSQL de teste; nao force limites nos
   saldos de producao para testar esse comportamento.

**Rollback:** preserve V5, pedidos e movimentos. Depois de qualquer pedido
CANCELLED existir, **nao volte ao backend da etapa 4**, cujo enum nao reconhece
esse estado. Prefira correcao progressiva ou uma versao que mantenha suporte
a CANCELLED. O frontend da etapa 4 tambem nao reconhece esse estado; preserve
esse suporte na interface ou interrompa a operacao de pedidos durante a
recuperacao. Nao apague pedidos, nao altere estados por SQL e nao reverta
movimentacoes manualmente para contornar o rollback.

### Swagger e teste manual de isolamento

Swagger agrega valor para esta etapa backend-first. Com `API_DOCS_ENABLED=true`,
entre normalmente pelo frontend e abra **no mesmo dominio**
`https://frontend-production-e620.up.railway.app/api/docs`.
OpenAPI JSON: `/api/openapi`. Sem login, a documentacao retorna 401.
Nao use o dominio publico do backend com o cookie do frontend.

1. Em Swagger, execute GET `/api/auth/csrf` e copie `token`. Em **Authorize**,
   preencha o esquema `csrf` com esse token. O cookie HttpOnly acompanha as
   requisicoes de mesma origem automaticamente; nao copie cookies para campos.
2. Crie uma loja com `{"name":"Loja de teste A"}`. Guarde o `id`, liste as
   lojas e consulte o detalhe. A loja deve ter papel OWNER.
3. Cadastre outra conta pelo frontend em uma janela anonima. Antes de vincular,
   essa conta nao deve listar a loja e deve receber 404 ao consultar seu UUID.
4. Pela conta proprietaria, adicione o e-mail da segunda conta como STAFF.
   Agora a segunda conta deve consultar a loja, mas receber 403 ao listar ou
   adicionar membros. Repita em outra loja com MANAGER para confirmar papeis
   diferentes para a mesma conta.
5. Tente repetir o vinculo (409), enviar role OWNER (400), fazer POST sem
   token CSRF (403) e consultar sem sessao (401). Depois de novo login, obtenha
   outro token CSRF e atualize Authorize.
6. Confirme que login e logout continuam funcionando. O mural de teste nao
   deve aparecer e `/api/mensagens` autenticado retorna 404.


## Contrato de autenticacao

Todas as respostas de erro da aplicacao usam `{ "message": "..." }`.
Cookies devem acompanhar as requisicoes (`credentials: include`).

| Metodo | Rota | Comportamento |
| --- | --- | --- |
| GET | `/api/auth/csrf` | Retorna `{token}`; cria sessao anonima |
| POST | `/api/auth/register` | `{name,email,password}`; 201; depois entre pela rota de login |
| POST | `/api/auth/login` | `{email,password}`; 200 com `{id,name,email}` |
| GET | `/api/auth/me` | Usuario atual (`id,name,email,platformAdmin,platformOwner,emailVerified`) ou 401 |
| POST | `/api/auth/password/forgot` | `{email}`; sempre 202, exista ou nao a conta; envia link valido por 30 min (no maximo um por minuto) |
| POST | `/api/auth/password/reset` | `{token,password}`; 204; token de uso unico; encerra todas as sessoes da conta; 400 se invalido/expirado |
| POST | `/api/auth/email/verify` | `{token}`; 204; link valido por 24 h, uso unico |
| POST | `/api/auth/email/resend` | Autenticado; 204; 429 se pedido ha menos de 1 minuto |
| POST | `/api/auth/logout` | Invalida a sessao no MongoDB; 204 |

Todo POST, inclusive cadastro, login e logout, exige `X-CSRF-TOKEN` obtido
com GET `/api/auth/csrf`. O frontend busca um token antes de cada escrita.
O identificador de sessao e o token CSRF sao renovados no login.
Sessoes expiram apos 30 minutos de inatividade. O cookie e de sessao do
navegador, HttpOnly e SameSite=Lax. A senha deve ter no minimo 12 caracteres
e no maximo 72 bytes UTF-8; o e-mail e normalizado para minusculas.

As rotas `/` e `/api/ola` continuam publicas. A API de mensagens de teste foi
retirada; rotas comerciais continuam exigindo sessao e protecao CSRF em POST.

### Recuperacao de senha e verificacao de e-mail

Os links dos e-mails apontam para `APP_PUBLIC_URL/?redefinir=TOKEN` e
`APP_PUBLIC_URL/?verificar=TOKEN`. Os tokens tem 256 bits, so o hash SHA-256 fica
na colecao `auth_tokens` (expira sozinha) e cada um e consumido de forma atomica.
Um novo pedido invalida os anteriores. Redefinir a senha tambem confirma o e-mail,
pois o link prova a posse da caixa de entrada. O login nao exige e-mail confirmado
(contas antigas continuam entrando); o front-end mostra um aviso com "Reenviar".
O envio e assincrono para a resposta de "esqueci a senha" nao revelar se a conta existe.

### Persistencia de sessoes

O projeto usa `spring-session-core` gerenciado pelo Spring Boot. O repositorio
MongoDB implementa `SessionRepository<MapSession>` e persiste somente o
principal autenticado e o token CSRF, sem serializacao Java e sem hash de senha.
Nao usa a linha pre-release do modulo Spring Session MongoDB 4.
Este repositorio atende o papel unico `USER`; novas permissoes exigem rever o
mapeamento explicito, e nao adicionar atributos de sessao arbitrarios.

### Limites operacionais

O limitador local permite 20 tentativas de login/cadastro por endereco remoto
a cada 15 minutos (429 com Retry-After), com memoria limitada. Em multiplas
replicas, implemente limite distribuido no gateway/Redis. A aplicacao nao confia
em X-Forwarded-For vindo diretamente do cliente: atras de proxy, o limite
pode agrupar clientes sob o IP do proxy. Configure rate limiting por cliente
na borda antes de abrir o servico ao publico.

Use o proxy de mesma origem do frontend em producao; cookies SameSite=Lax
nao foram projetados para front e API em sites independentes.
Recuperacao de senha, verificacao de e-mail, MFA, regras comerciais e
provisionamento de infraestrutura nao estao incluidos.

## Proximas entregas pequenas

1. **Fundacao:** PostgreSQL, migracao V1, lojas, vinculos, isolamento e Swagger.
2. **Catalogo:** migracao V2, seletor de loja, catalogo paginado e cadastro
   autorizado. Chaves de React Query incluem usuario, loja e pagina.
3. **Estoque:** migracao V3, estoque inteiro por loja, historico auditavel,
   operacoes atomicas e idempotencia.
4. **Pedidos:** migracao V4, pedidos internos com preco historico,
   rascunho, confirmacao atomica e idempotencia.
5. **Cancelamento:** migracao V5, cancelamento integral auditado e estorno
   atomico/idempotente de estoque.
6. **Entrega atual:** migracao V13, edicao de produto com versao, custo restrito,
   NCM/CFOP e historico de preco.
7. **Entrega atual:** migracao V14, venda de balcao (cliente, vendedor, frete, desconto por item, custo congelado).
8. **Entrega atual:** migracao V15, formas de pagamento, pagamentos multiplos por venda e contas a receber.
9. **Entrega atual:** migracao V16, entregas e montagem.
10. **Entrega atual:** migracao V17, comissao congelada na confirmacao e relatorios de vendas.
11. **Entrega atual:** migracao V18, loja de saida por item.
12. **Proxima:** piloto em uma loja e, por fim, NF-e via arquivo TXT.

Cada etapa deve ser testada e aprovada no Railway antes de iniciar a seguinte.
Ainda nao e uma plataforma de vendas completa nem liberacao para operacao financeira.

## Testes

```bash
./gradlew test
```

Os testes inicializam MongoDB 7 e PostgreSQL 17 reais com Testcontainers: Docker funcional e
acesso para baixar a imagem sao obrigatorios. Nenhuma conexao de producao e
usada. Os testes cobrem cadastro, hash de senha, login, cookies, fixacao de
sessao, CSRF, CORS, expiracao, logout, retirada da API de mensagens e limite de tentativas.
O modulo de lojas adiciona testes de isolamento entre lojas, papeis por
vinculo, paginacao, rollback de criacao loja/OWNER, Flyway, Swagger autenticado
e healthcheck. Os containers usam portas aleatorias, sem dados de producao.
O catalogo cobre persistencia decimal, unicidade concorrente de SKU, isolamento,
permissoes, validacao e paginacao. A atualizacao de um esquema V1 com lojas e
vinculos existentes para V2 e testada separadamente, inclusive sua reaplicacao
idempotente pelo Flyway.
O estoque cobre entradas/saidas, limites inteiros, saldo insuficiente,
autorizacao/CSRF, isolamento por produto/loja, reenvio idempotente, entradas
e saidas concorrentes, rollback se o historico falhar e migracao V2 para V3
sem inventar quantidades para produtos existentes.
Pedidos cobrem snapshots monetarios e totais grandes sem perda de precisao,
criacao/confirmacao idempotentes sob concorrencia, autorizacao/CSRF, isolamento,
validacao/paginacao, rollback de baixa parcial, disputa pelo mesmo estoque
e migracao V3 para V4 sem alterar produtos/saldos existentes.
Cancelamento cobre rascunho sem estoque, estorno integral do confirmado,
auditoria, motivo e reenvios, autorizacao/CSRF, isolamento, rollback por estouro
de saldo, cancelamentos concorrentes, disputa confirmacao/cancelamento e
migracao V4 para V5 com snapshots/saldos/auditoria preservados.

## Colaboradores (STAFF) criam pedidos

- STAFF cria rascunhos de pedido e registra pagamentos nos rascunhos que ele mesmo criou; nao ve custo.
- O vendedor do pedido e forcado ao vendedor vinculado ao usuario; OWNER/MANAGER escolhem entre os vendedores ativos via `GET /api/stores/{storeId}/sellers`.
- Confirmar e cancelar pedidos continua restrito a OWNER/MANAGER.
- A emissao de NF-e permanece no sistema legado durante o piloto (Etapa 12 geraria o TXT para o emissor).

## Venda rápida (equivalente ao módulo Vendas do legado)

- Cada pedido tem número sequencial por loja (`number`, migration V19; pedidos antigos foram numerados por data), equivalente ao "Venda Nº" do legado.
- `GET /api/stores/{storeId}/products?q=` busca por SKU ou nome no servidor (SKU exato primeiro).
- `GET /api/stores/{storeId}/orders?status=&q=` filtra por situação e por número da venda ou nome do cliente.
- Na tela de pedidos: busca de produto por código/nome com Enter para incluir (repetir soma a quantidade), total estimado ao vivo, filtros de vendas e impressão do pedido.
