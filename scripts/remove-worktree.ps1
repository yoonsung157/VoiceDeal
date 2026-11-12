<#
Removes a finished session worktree in one go: folder, .git/worktrees record, and its branch.

  ./scripts/remove-worktree.ps1 <name-or-path> [-DryRun]

<name> means $env:USERPROFILE/vd-worktrees/<name>. Stops before touching anything when the folder
has uncommitted changes or its branch is not merged into origin/main. Branches are deleted with
`git branch -d` only (never -D). Run it from the main clone or any other worktree, not from the
worktree being removed.
#>
param(
    [Parameter(Mandatory = $true, Position = 0)][string]$Target,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'

function Invoke-Git([string[]]$GitArgs) {
    # PowerShell 5.1 turns native stderr into errors; keep them as plain text here.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & git -C $script:repo @GitArgs 2>&1 | ForEach-Object { "$_" }
        $script:gitExit = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previous }
    return $out
}
function Normalize([string]$Path) {
    return [IO.Path]::GetFullPath($Path).TrimEnd('\', '/').Replace('/', '\').ToLowerInvariant()
}
function Step([string]$Message, [scriptblock]$Action) {
    if ($DryRun) { Write-Host "[dry-run] $Message"; return }
    Write-Host $Message
    & $Action
}

$script:repo = (& git -C $PSScriptRoot rev-parse --path-format=absolute --git-common-dir 2>$null)
if ($LASTEXITCODE -ne 0 -or !$script:repo) { throw 'Not inside a git repository.' }
$commonDir = $script:repo
$script:repo = Split-Path -Parent $commonDir

$path = if ($Target -match '[\/]') { $Target } else { Join-Path $env:USERPROFILE "vd-worktrees/$Target" }
$path = [IO.Path]::GetFullPath($path)
$key = Normalize $path
$name = Split-Path -Leaf $path

if ($key -eq (Normalize $script:repo)) { throw 'Refusing to remove the main clone.' }
$here = Normalize (Get-Location).Path
if ($here -eq $key -or $here.StartsWith("$key\")) { throw 'Current directory is inside the worktree to remove. cd elsewhere first.' }

# Find the worktree entry, its branch, and its admin record (.git/worktrees/<id>).
$branch = $null; $listed = $false; $current = $null
foreach ($line in (Invoke-Git @('worktree', 'list', '--porcelain'))) {
    if ($line -like 'worktree *') { $current = Normalize $line.Substring(9) }
    elseif ($current -eq $key -and $line -like 'branch refs/heads/*') { $branch = $line.Substring(18) }
    if ($current -eq $key) { $listed = $true }
}
$adminDir = $null
$records = Join-Path $commonDir 'worktrees'
if (Test-Path -LiteralPath $records) {
    foreach ($dir in Get-ChildItem -LiteralPath $records -Directory) {
        $gitdirFile = Join-Path $dir.FullName 'gitdir'
        if (!(Test-Path -LiteralPath $gitdirFile)) { continue }
        $recorded = (Get-Content -LiteralPath $gitdirFile -TotalCount 1).Trim()
        if ((Normalize (Split-Path -Parent $recorded)) -eq $key) { $adminDir = $dir.FullName; break }
    }
}
if (!$branch -and !$listed) {
    # Leftover from an earlier half-finished cleanup: fall back to the codex/<name> convention.
    Invoke-Git @('show-ref', '--verify', '--quiet', "refs/heads/codex/$name") | Out-Null
    if ($script:gitExit -eq 0) { $branch = "codex/$name" }
}
if (!$listed -and !$adminDir -and !$branch -and !(Test-Path -LiteralPath $path)) {
    Write-Host "Nothing to clean for $path."
    exit 0
}

# Safety checks before changing anything.
if (Test-Path -LiteralPath (Join-Path $path '.git')) {
    $dirty = Invoke-Git @('-C', $path, 'status', '--porcelain')
    if ($script:gitExit -eq 0 -and $dirty) {
        Write-Host ($dirty -join "`n")
        throw "Uncommitted changes in $path. Commit or discard them first; nothing was removed."
    }
}
if ($branch) {
    Invoke-Git @('fetch', '-q', 'origin', 'main') | Out-Null
    if ($script:gitExit -ne 0) { Write-Host 'git fetch failed; checking against the local origin/main instead.' }
    Invoke-Git @('merge-base', '--is-ancestor', $branch, 'origin/main') | Out-Null
    if ($script:gitExit -ne 0) {
        throw "Branch $branch is not merged into origin/main. Merge it first (or delete it yourself if it is abandoned); nothing was removed."
    }
}

Write-Host "Worktree: $path"
Write-Host "Branch:   $(if ($branch) { $branch } else { '(none / detached)' })"
Write-Host "Record:   $(if ($adminDir) { $adminDir } else { '(none)' })"

if ($listed -and (Test-Path -LiteralPath $path)) {
    Step 'git worktree remove' {
        Invoke-Git @('worktree', 'remove', $path) | Out-Host
        if ($script:gitExit -ne 0) { Write-Host 'git worktree remove failed; removing leftovers by hand.' }
    }
}
if (Test-Path -LiteralPath $path) {
    Step "Remove folder $path" { Remove-Item -LiteralPath $path -Recurse -Force }
}
if ($adminDir -and (Test-Path -LiteralPath $adminDir)) {
    # OneDrive can mark the record read-only, which makes git fail with "Permission denied".
    Step "Remove record $adminDir" { Remove-Item -LiteralPath $adminDir -Recurse -Force }
}
Step 'git worktree prune' { Invoke-Git @('worktree', 'prune') | Out-Null }
if ($branch) {
    Step "git branch -d $branch" {
        $out = Invoke-Git @('branch', '-d', $branch)
        $out | Out-Host
        if ($script:gitExit -ne 0) { throw "git branch -d $branch failed (it is merged into origin/main; check its upstream). Folder and record are already gone." }
    }
}

if (!$DryRun) {
    $left = @()
    if (Test-Path -LiteralPath $path) { $left += $path }
    if ($adminDir -and (Test-Path -LiteralPath $adminDir)) { $left += $adminDir }
    if ($branch) { Invoke-Git @('show-ref', '--verify', '--quiet', "refs/heads/$branch") | Out-Null; if ($script:gitExit -eq 0) { $left += $branch } }
    if ($left) { throw "Still left: $($left -join ', ')" }
    Write-Host 'Done: folder, record and branch are gone.'
}
