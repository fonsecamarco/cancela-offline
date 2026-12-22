$ErrorActionPreference = 'Stop'

function Executar-Compose {
    docker compose @args
    if ($LASTEXITCODE -ne 0) {
        throw "Docker Compose falhou ao executar: $args"
    }
}

function Consultar-Local($sql) {
    Executar-Compose exec -T postgres psql -XAt -v ON_ERROR_STOP=1 -U cancela -d cancela -c $sql
}

Executar-Compose up -d --build --wait --wait-timeout 90
Executar-Compose stop postgres-central
if ((Executar-Compose ps --services --status exited postgres-central) -ne 'postgres-central') {
    throw 'O banco central deveria estar parado antes do registro do ticket.'
}

$base = 'http://127.0.0.1:8080'
$entrada = Invoke-WebRequest -UseBasicParsing -TimeoutSec 10 -Uri "$base/entradas" `
    -Method Post -ContentType 'application/json' -Body '{"pista":"entrada-1"}'
if ($entrada.StatusCode -ne 201) {
    throw "A entrada deveria retornar HTTP 201. Recebido: $($entrada.StatusCode)."
}
$ticket = [guid]::Parse(($entrada.Content | ConvertFrom-Json).id)

$saida = Invoke-WebRequest -UseBasicParsing -TimeoutSec 10 -Uri "$base/tickets/$ticket/saida" -Method Post
if ($saida.StatusCode -ne 200) {
    throw "A saída deveria retornar HTTP 200. Recebido: $($saida.StatusCode)."
}

$eventosLocais = @(Consultar-Local "SELECT tipo || '|' || id FROM outbox
    WHERE ticket_id = '$ticket' AND enviado_em IS NULL ORDER BY tipo")
if ($eventosLocais.Count -ne 2 -or $eventosLocais[0] -notlike 'ENTRADA_REGISTRADA|*' `
    -or $eventosLocais[1] -notlike 'SAIDA_REGISTRADA|*') {
    throw "O ticket $ticket deveria ter uma entrada e uma saída pendentes. Encontrado: $eventosLocais"
}
Write-Host "Ticket $ticket registrado com o central parado. Entrada HTTP 201, saída HTTP 200 e duas pendências locais."

Executar-Compose up -d --wait --wait-timeout 60 postgres-central
$limite = (Get-Date).AddSeconds(45)
do {
    $pendencias = Consultar-Local "SELECT count(*) FROM outbox WHERE ticket_id = '$ticket' AND enviado_em IS NULL"
    if ($pendencias -eq '0') {
        break
    }
    Start-Sleep -Seconds 1
} while ((Get-Date) -lt $limite)
if ($pendencias -ne '0') {
    throw "A outbox ainda tem $pendencias pendência(s) para o ticket $ticket após a reconexão."
}

$eventosCentrais = Executar-Compose exec -T postgres-central psql -XAt -v ON_ERROR_STOP=1 `
    -U cancela -d cancela_central -c "SELECT tipo || '|' || evento_id FROM movimento WHERE ticket_id = '$ticket' ORDER BY ordem"
if (($eventosCentrais -join ',') -cne ($eventosLocais -join ',')) {
    throw "Eventos fora da ordem esperada para o ticket $ticket. Esperado: $eventosLocais. Encontrado: $eventosCentrais"
}
Write-Host "Ticket $ticket sincronizado. O central recebeu entrada e saída em ordem, com os UUIDs originais, e a outbox ficou sem pendências."
