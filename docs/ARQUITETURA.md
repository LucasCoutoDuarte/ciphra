# Ciphra: arquitetura e especificação de segurança

Aprovado por Lucas no Ciclo 1 e atualizado no Ciclo 2. Os formatos das seções 5 e 7 ficam congelados ao fim do Ciclo 2.

## 1. Decisões

| Tema | Decisão | Situação |
|---|---|---|
| Módulos | Um único módulo, `:app` | Aprovada |
| Injeção de dependências | Manual, por construtor | Exigida no pedido |
| Argon2id | Bouncy Castle 1.87 | Escolhida por Lucas |
| Biometria | `BiometricPrompt` do Android, a partir da API 28; na 26 e 27, só senha mestra | Aprovada |
| Armazenamento | Arquivo binário próprio, com cifra por registro, sem SQLite | Aprovada |
| SDK | `compileSdk 36`, `targetSdk 35`, `minSdk 26` | Aprovada |
| `applicationId` | `app.ciphra` | Aprovada; não pode mudar depois de publicado |

O arquivo próprio foi preferido ao SQLite porque o pedido exige escrita por arquivo temporário, `fsync` e rename. O SQLite grava de outra forma e deixa páginas livres e WAL no disco.

`compileSdk 36` é a plataforma já instalada. As versões mais novas de Compose (BOM 2026.08.00 em diante) e `core` (1.19 em diante) exigem a 37, e instalá-la mudaria o SDK global.

## 2. Árvore de pacotes

Todos os pacotes já existem. A coluna indica o ciclo em que cada um nasceu.

```
app.ciphra
├── MainActivity.kt        Ciclo 1  ponto de entrada
├── CiphraApp.kt           Ciclo 3  injeção manual, ciclo de vida, FLAG_SECURE
├── crypto/                Ciclo 2  Argon2id, AES-GCM, DEK/KEK, zeramento
├── storage/               Ciclo 2  formato do cofre, escrita atômica, backoff
├── session/               Ciclo 3  sessão, bloqueio automático, biometria
├── ui/                    Ciclo 3  criação e desbloqueio
│   └── vault/             Ciclo 4  lista, busca, edição, gerador
├── vault/                 Ciclo 4  modelo, repositório, gerador de senhas
└── backup/                Ciclo 5  exportação e importação
```

`crypto`, `storage`, `vault` e `backup` não dependem de classes do Android sempre que possível, para rodarem nos testes da JVM.

## 3. Lista fechada de dependências

### No APK

| Dependência | Versão | Entra | Justificativa |
|---|---|---|---|
| `androidx.compose:compose-bom` | 2026.06.01 | Ciclo 1 | Fixa as versões do Compose; a mais nova verificada que aceita `compileSdk 36` |
| `androidx.compose.ui:ui` | 1.11.4 (BOM) | Ciclo 1 | Interface |
| `androidx.compose.material3:material3` | 1.4.0 (BOM) | Ciclo 1 | Material 3 |
| `androidx.activity:activity-compose` | 1.13.1 | Ciclo 1 | Liga a Activity ao Compose |
| `org.bouncycastle:bcprov-jdk18on` | 1.87 | Ciclo 2 | Só o Argon2id; o R8 remove o resto |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.11.0 | Ciclo 3 | Tira KDF e disco da thread principal |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.10.0 | Ciclo 3 | ViewModels; a 2.11.1 exige `compileSdk 37` |

### Build e testes, fora do APK

| Dependência | Versão | Entra |
|---|---|---|
| Android Gradle Plugin | 9.5.3 | Ciclo 1 |
| Kotlin e plugin do Compose | 2.4.21 | Ciclo 1 |
| Gradle, com SHA-256 fixado | 9.9.4 | Ciclo 1 |
| `junit:junit` | 4.13.2 | Ciclo 2 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.11.0 | Ciclo 3 |

AES-GCM, `SecureRandom`, Keystore e SAF vêm da plataforma. Ficam de fora: Room, Hilt, Navigation, DataStore, kotlinx-serialization, pacote de ícones e `security-crypto`.

## 4. Criptografia

### Hierarquia

```
Senha mestra ──Argon2id(salt)──> KEK ──AES-256-GCM──> DEK (256 bits, aleatória)
Biometria ──Keystore──> chave AES não exportável ──AES-256-GCM──> mesma DEK
DEK ──AES-256-GCM──> registros e selo do cofre
```

A senha mestra nunca é gravada. Trocar a senha gera novo salt e nova KEK e só recifra a DEK.

### Argon2id

| Parâmetro | Valor |
|---|---|
| Versão | 0x13 |
| Memória padrão | 65536 KiB (64 MiB) |
| Iterações padrão | 3 |
| Paralelismo | 1 |
| Salt | 16 bytes de `SecureRandom`, novo a cada cofre, troca de senha e backup |
| Saída | 32 bytes |
| Mínimo aceito | 19456 KiB e 2 iterações |
| Máximo aceito | 262144 KiB e 10 iterações |

- O mínimo é a base atual da OWASP. O padrão usa 3,4 vezes mais memória que ela.
- `p=1` porque a Bouncy Castle calcula as faixas em sequência; mais faixas só ajudariam o atacante.
- Na criação do cofre, o app mede o tempo. Acima de 2 s, tenta nesta ordem: 64 MiB/2, 46 MiB/2, 19 MiB/2. Nunca desce do mínimo.
- O máximo impede que um backup malicioso esgote a memória. A validação acontece antes da derivação.
- A senha é convertida de `CharArray` para UTF-8 sem passar por `String`, após normalização NFC. A normalização da plataforma cria uma `String`, então só é aplicada quando há caracteres fora do ASCII.

### AES-256-GCM

- Tag de 128 bits. Nonce de 96 bits, novo a cada operação, via `SecureRandom`.
- Exceção: na chave biométrica, o próprio Keystore gera o nonce e recusa um fornecido pelo app. Ele também é aleatório e único por operação.
- Limite de 2^32 operações por chave, muito acima do uso esperado.
- Qualquer falha de tag vira um único erro, sem dizer qual parte falhou.

### Memória

Senhas, KEK, DEK e registros decifrados ficam em `CharArray`/`ByteArray`, zerados em `finally`. Limites conhecidos:

- `SecretKeySpec` e os provedores de criptografia fazem cópias internas que o app não consegue zerar.
- Campos de texto do Compose usam `String`, que é imutável. O texto digitado pode ficar na RAM até o coletor de lixo agir. O Ciclo 3 deve reduzir essa exposição.
- O coletor de lixo pode mover arrays e deixar cópias antigas.

## 5. Formato do cofre, v1

Arquivo `noBackupFilesDir/vault.cph`. Inteiros em big-endian.

| Campo | Bytes |
|---|---|
| Magic `CPHV` | 4 |
| Versão do formato | 2 |
| `vaultId` aleatório | 16 |
| ID do KDF (1 = Argon2id 0x13) | 1 |
| Memória, em KiB | 4 |
| Iterações | 4 |
| Paralelismo | 1 |
| Salt | 16 |
| Nonce da DEK | 12 |
| DEK cifrada + tag | 48 |
| Geração do arquivo | 8 |
| Quantidade de registros | 4 |
| Registros | variável |
| Nonce do selo | 12 |
| Selo cifrado + tag | 48 |

Cada registro: `recordId` (16), versão (8), nonce (12), tamanho (4), conteúdo cifrado + tag.

Dados associados (AAD), sempre com prefixo próprio para impedir troca entre contextos:

| Operação | AAD |
|---|---|
| DEK | `ciphra/dek/v1` + todos os bytes do cabeçalho até o salt |
| Registro | `ciphra/rec/v1` + `vaultId` + `recordId` + versão do registro |
| Selo | `ciphra/seal/v1` + `vaultId` + geração |

- O selo cifra o SHA-256 de todos os bytes anteriores. Ele detecta registro removido, repetido, reordenado ou trocado por versão antiga dentro do arquivo.
- Conteúdo decifrado de cada registro: versão do conteúdo (2 bytes, valor 1), criação (8) e alteração (8) em milissegundos UTC, depois título, usuário, senha, URL, notas e categoria, nessa ordem, cada um com tamanho (4) e texto UTF-8.
- O arquivo tem limite de 64 MiB.
- Quantidade de registros, tamanhos aproximados, versões e parâmetros do KDF são visíveis para quem tiver o arquivo. Títulos e URLs não são.

### Escrita atômica

1. Grava `vault.cph.tmp` no mesmo diretório.
2. `fsync` no arquivo e fechamento.
3. Relê, compara byte a byte e confere o selo.
4. Rename atômico sobre `vault.cph`.
5. `fsync` no diretório. Se falhar, a gravação é mantida, pois o arquivo novo já está íntegro no lugar.

Na abertura, um `.tmp` restante é descartado e nunca promovido. Uma queda em qualquer passo deixa o arquivo antigo ou o novo, inteiro.

## 6. Biometria e força bruta

### Biometria

1. Com o cofre aberto, o app cria no `AndroidKeyStore` uma chave AES-256-GCM com `setUserAuthenticationRequired(true)`, autenticação a cada uso, só biometria forte e `setInvalidatedByBiometricEnrollment(true)`.
2. Tenta StrongBox na API 28+. Sem suporte, usa o Keystore comum.
3. O `Cipher` passa pelo `BiometricPrompt` em um `CryptoObject` e cifra a DEK. AAD: `ciphra/bio/v1` + `vaultId`.
4. O resultado vai para `noBackupFilesDir/bio.cph`: versão (2 bytes), nonce (12), DEK cifrada + tag (48).
5. No desbloqueio, a biometria libera o `Cipher` que decifra a DEK.

Nova digital cadastrada, chave invalidada ou falha: o app apaga a chave e o arquivo e pede a senha mestra. A biometria exige `USE_BIOMETRIC`, autorizada por Lucas no Ciclo 3.

### Atraso progressivo

- 1ª à 4ª falha: sem atraso. 5ª: 30 s. Depois dobra a cada falha, até 1 hora.
- A tentativa é gravada com `fsync` **antes** da derivação, então encerrar o app não a apaga. O acerto zera o contador.
- A espera usa o relógio monotônico e o contador de boots. Mudar a hora não ajuda, e reiniciar recomeça a espera.
- O cofre nunca é apagado por excesso de tentativas.
- Isso só protege o uso pelo app. Contra cópia do arquivo, a defesa é o Argon2id e a força da senha.

### Bloqueio e área de transferência (Ciclo 3)

- **Bloqueio:** ao sair do app, após o tempo escolhido (0, 30, 60 ou 300 s; padrão 60 s), ou ao desligar a tela. Um desbloqueio em andamento é descartado se o app for bloqueado no meio.
- **Temporizadores:** o Android pode congelar apps em segundo plano. Por isso há um temporizador comum e um alarme do sistema, e vale o que disparar primeiro. A volta ao app também confere o tempo. O alarme sem permissão é inexato: com o app congelado, a limpeza da RAM e da área de transferência pode atrasar. A tela desligada também pode ser avisada com atraso a um app congelado.
- **Área de transferência:** limpa 30 s após a cópia, sem conferir o conteúdo, porque o Android não deixa ler a área em segundo plano. Pode apagar algo copiado depois.
- **Senha mestra:** mínimo de 10 caracteres e 40 bits na estimativa local. A estimativa não usa dicionário completo.
- **Campos de senha:** não são salvos no estado da Activity, são apagados ao sair do app e ficam fora do preenchimento automático.

### Dados na tela (Ciclo 4)

- **Lista e busca:** título, usuário, URL e categoria são decifrados para a memória ao abrir o cofre. São `String`, exigida pela interface: ao bloquear, o app descarta as referências, mas o conteúdo só some com o coletor de lixo.
- **Senha e notas:** só são decifradas ao abrir, editar, mostrar ou copiar o item. A busca não inclui as notas.
- **Senha visível:** começa oculta e se oculta após 15 s ou ao sair do app.
- **Edição:** o formulário sobrevive à rotação, mas é apagado no bloqueio. Alterações não salvas se perdem.

## 7. Formato do backup, v1

Extensão `.ciphra`, gravado e lido pelo SAF.

| Campo | Bytes |
|---|---|
| Magic `CPHB` | 4 |
| Versão do formato | 2 |
| `backupId` aleatório | 16 |
| Parâmetros do KDF, como no cofre | 10 |
| Salt próprio | 16 |
| Nonce | 12 |
| Tamanho do conteúdo | 8 |
| Conteúdo cifrado + tag | variável |

- A chave vem de uma senha informada na exportação, com Argon2id e salt próprio. A DEK do cofre nunca sai do aparelho.
- AAD: `ciphra/backup/v1` + todo o cabeçalho.
- O tamanho do conteúdo inclui a tag. O conteúdo em claro tem a quantidade de registros (4) e, para cada um, `recordId` (16), tamanho (4) e os mesmos bytes do registro no cofre (seção 5).
- O custo do Argon2id é sempre o padrão, mesmo que o cofre use um menor. Só cai para o mínimo se faltar memória no aparelho.
- Na exportação, o arquivo é decifrado e conferido antes da gravação, e relido depois dela.
- Importação: confere magic, versão, tamanho e limites antes do Argon2id. Depois decifra tudo, valida cada registro, recifra com a DEK atual e grava em uma única escrita atômica. Qualquer erro antes do rename mantém o cofre intacto.
- Mesclagem: vale a alteração mais recente de cada item; no empate, fica a do cofre. Itens que só existem no cofre permanecem. Itens excluídos do cofre voltam se estiverem no backup. A comparação usa o relógio do aparelho.
- Durante o seletor de arquivos o cofre pode bloquear. Só o arquivo já cifrado ou o endereço do arquivo atravessam essa etapa.

## 8. Matriz de ameaças

| # | Ameaça | Defesa | Ciclo | Risco restante |
|---|---|---|---|---|
| 1 | Cópia do arquivo e ataque offline | Argon2id 64 MiB, DEK aleatória | 2 | Senha mestra fraca |
| 2 | Adulteração do cofre | GCM, AAD e selo | 2 | Perda de disponibilidade |
| 3 | Troca do arquivo inteiro por versão antiga válida | Contador de geração | 2 | **Não detectável com garantia offline** |
| 4 | Corrupção por queda de energia | Escrita atômica e releitura | 2 | Defeito físico; backup ajuda |
| 5 | Tentativas repetidas no app | Atraso persistido | 2 e 3 | Não cobre a ameaça 1 |
| 6 | Aparelho desbloqueado em mãos alheias | Bloqueio em 60 s e ao desligar a tela | 3 | Janela até o bloqueio |
| 7 | Digital nova cadastrada por terceiro | Invalidação da chave | 3 | Digital já cadastrada continua válida |
| 8 | Captura de tela, gravação, apps recentes | `FLAG_SECURE` | 3 | Foto com outra câmera |
| 9 | Leitura da área de transferência | Marca de sensível, limpeza em 30 s | 3 | Teclado e apps com acesso durante os 30 s |
| 10 | Vazamento pela rede | Sem permissão de rede | 1 | Outro app aberto pelo usuário |
| 11 | Backup automático do sistema | `allowBackup=false` e regras de exclusão | 1 | Ferramentas de fabricante com privilégio |
| 12 | Leitura da RAM | Zeramento e bloqueio | 2 e 3 | Limites da seção 4 |
| 13 | Backup malicioso | Limites, AEAD e validação antes da troca | 5 | Nenhum conhecido |
| 14 | Dependência comprometida | Lista fechada, versões exatas, SHA-256 do Gradle | 1 | Bibliotecas ainda sem hash fixado |
| 15 | Root, malware com privilégio, teclado malicioso | Fora do alcance | n/a | **Não coberto** |
| 16 | Esquecimento da senha mestra | Aviso na criação | 3 | **Dados irrecuperáveis, por projeto** |

### Limite do bloqueio automático

Com o app congelado pelo Android, o bloqueio e a limpeza podem atrasar. Os detalhes estão na seção 6.

## 9. Manifest

A única permissão declarada é `USE_BIOMETRIC`. O Manifest mesclado contém `app.ciphra.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, criada pelo `androidx.core`: é interna do app, com proteção `signature`, e não dá acesso a recurso algum do sistema.

As bibliotecas também adicionam o `InitializationProvider`, não exportado, e o `ProfileInstallReceiver`, exportado mas restrito a quem tem a permissão de sistema `DUMP`. A remoção pode ser avaliada no Ciclo 6.

## 10. Release e auditoria (Ciclo 6)

- **R8:** código e recursos reduzidos e ofuscados. As regras estão em `app/proguard-rules.pro` e removem toda chamada a `android.util.Log`, inclusive das bibliotecas.
- **Tamanho:** 1,40 MB sem assinatura. A meta era menos de 15 MB.
- **Permissões finais:** `USE_BIOMETRIC` e a permissão interna do `androidx.core` (seção 9). Nenhuma de rede.
- **`java.util.Random`:** aparece no APK só em bibliotecas, para códigos de requisição e atrasos de tarefas. As chaves, os nonces, os salts e o gerador de senhas usam `SecureRandom`.
- **`ProfileInstallReceiver`:** mantido, porque acelera a inicialização. É exportado, mas só aceita quem tem a permissão de sistema `DUMP`.
- **Árvore completa de dependências:** `docs/DEPENDENCIAS.txt`.
- **Assinatura:** o APK release sai sem assinatura. A chave de publicação é criada e guardada por Lucas. Quem a perder não consegue mais atualizar o app instalado.

### Verificar a cada release

1. `./gradlew clean test lint assembleRelease`
2. `aapt2 dump permissions` no APK: nenhuma permissão além das duas acima.
3. Instalar por cima da versão anterior, abrir o cofre e restaurar um backup antigo.
