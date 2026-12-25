# EtereaSoulBind

Item vinculado ao dono para Paper 1.21.8: **keepInventory por item**,
sem empréstimo e sem transferência. Parte da suíte Eterea, de
**BrattiMc**.

## Como funciona

- `/vincular` abre o menu (3 estágios, no padrão visual do servidor)
  e vincula o item da mão por **2 Cash** (configurável), cobrados
  pela API do EtereaEconomy só se o vínculo der certo — falhou,
  reembolsa automático.
- Item vinculado **fica no inventário ao morrer**, sempre, nos
  mesmos slots, independente do gamerule `keepInventory`.
- Só o dono usa, equipa e pega. Não dropa com Q, não entra em baú
  comum, shulker, bundle, trade, leilão, correio, loja, item frame,
  armor stand ou funil. Pode guardar no **ender chest** e no
  **cofre próprio** (ChestPlus, detecção configurável).
- Se cair no chão por algum caminho excepcional, fica indestrutível
  (lava, cacto, fogo, void, explosão, despawn, limpeza de drops) e
  o dono retorna pelo menu `/soulbind`.
- Item de outro dono encontrado com alguém é confiscado e devolvido
  ao dono ou ao cofre de retorno do plugin, com log.
- Limite padrão de 3 vínculos, expansível por permissão
  (`eterea.soulbind.limit.5`, `.limit.10`). Desvincular pelo menu
  custa 5 Cash com cooldown de 24h (configurável).
- Durabilidade normal: se quebrar pelo uso, o vínculo encerra.

## Instalação

1. Coloque `EtereaSoulBind-1.0.0.jar` em `plugins/` e reinicie.
2. Requer EtereaEconomy para cobrar em Cash (softdepend: sem ele,
   vínculo com custo é recusado; custo 0 funciona sem economia).
3. Ajuste `plugins/EtereaSoulBind/config.yml`, `messages.yml` e
   `menus.yml`; recarregue com `/soulbind reload` (config inválida
   mantém a anterior — fail-closed).
4. Confira a detecção do cofre do ChestPlus e a proteção no
   ClearDrops+ seguindo o LEIA-ME da entrega.

## Comandos e permissões

| Comando | O que faz |
|---|---|
| `/vincular` | Menu de vincular/desvincular o item da mão |
| `/soulbind` | Menu dos seus itens vinculados (estado e retorno) |
| `/soulbind retornar <id>` | Retorna um item que está no chão/cofre |
| `/soulbind desvincular` | Desvincula o item da mão (custo/cooldown) |
| `/soulbind reload` | Recarrega configs (admin) |
| `/soulbind admin bind <jogador>` | Vincula o item da sua mão para o jogador |
| `/soulbind admin unbind` | Remove o vínculo do item da mão |
| `/soulbind admin inspecionar` | Dono/estado/ID do item da mão |
| `/soulbind admin retornar <jogador>` | Retorna todos os itens recuperáveis dele |

Permissões: `eterea.soulbind.use` (padrão: todos),
`eterea.soulbind.admin` (op), `eterea.soulbind.bypass` (staff,
ignora travas), `eterea.soulbind.limit.5` / `.limit.10`.

Placeholders (PlaceholderAPI): `%etereasoulbind_vinculados%`,
`%etereasoulbind_limite%`, `%etereasoulbind_mao_vinculado%`,
`%etereasoulbind_mao_dono%`.

API pública via ServicesManager: `dev.eterea.soulbind.api.SoulBindAPI`
(`isBound`, `ownerOf`, `bindIdOf`, `countBound`, `bindIdsOf`).

## Créditos

Plugin próprio de **BrattiMc** (suíte Eterea), escrito do zero para o
servidor Eterea. A ideia de vincular itens ao dono foi inspirada no
[ItemSoulBind](https://github.com/mk7a-mc/ItemSoulBind), de **mk7a**,
que o servidor usava antes — créditos ao autor original pela ideia.
Este projeto **não contém código do ItemSoulBind**: foi refeito do
zero (keepInventory por item, sem empréstimo, menu próprio e cobrança
pela API do EtereaEconomy) e não lê itens vinculados pelo plugin
antigo.
