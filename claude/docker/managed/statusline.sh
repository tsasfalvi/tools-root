#!/usr/bin/env bash
# Claude Code status line: current directory (stable color per directory name), git branch, model, context usage, cost.
# Requires: jq, git

# Single jq call; unit separator (non-whitespace) so empty fields don't collapse
input=$(cat)
IFS=$'\x1f' read -r model dir ctx cost lim5 lim7 chit cwarm < <(jq -r '[
  (.model.display_name // "?"),
  (.workspace.current_dir // .cwd // "."),
  (.context_window.used_percentage // "" | tostring),
  (.cost.total_cost_usd // 0 | tostring),
  (.rate_limits.five_hour.used_percentage // "" | tostring),
  (.rate_limits.seven_day.used_percentage // "" | tostring),
  (.prompt_cache.hit_ratio // "" | tostring),
  (.prompt_cache.warm | if . == null then "" else tostring end)
] | join("\u001f")' <<<"$input")

# Current directory: only the last two path components (e.g. /a/b/workspace/foo -> workspace/foo)
trimmed=${dir%/}
if [ -z "$trimmed" ]; then
  cwd=/
else
  last=${trimmed##*/}
  parent=${trimmed%/*}
  parent=${parent##*/}
  if [ -n "$parent" ]; then cwd="$parent/$last"; else cwd="$last"; fi
fi
name=${dir##*/}
[ -z "$name" ] && name=/

# Every section is capped at 30 chars: path keeps its end, branch/model keep their beginning
max=30
if [ ${#cwd} -gt $max ]; then cwd="…${cwd: -$((max - 1))}"; fi
if [ ${#model} -gt $max ]; then model="${model:0:$((max - 1))}…"; fi

# Stable color per project name, so each tab/project looks different
palette=(31 32 33 34 35 36 91 92 93 94 95 96)
hash=$(printf '%s' "$name" | cksum | cut -d' ' -f1)
color=${palette[$((hash % ${#palette[@]}))]}

# Git info, cached for 5s (git status can be slow in big repos)
branch=""
if git -C "$dir" rev-parse --git-dir >/dev/null 2>&1; then
  cache="/tmp/claude-statusline-$(printf '%s' "$dir" | cksum | cut -d' ' -f1)"
  now=$(date +%s)
  if [ -f "$cache" ] && [ $((now - $(stat -c %Y "$cache" 2>/dev/null || stat -f %m "$cache"))) -lt 5 ]; then
    branch=$(cat "$cache")
  else
    b=$(git -C "$dir" branch --show-current 2>/dev/null)
    [ -z "$b" ] && b=$(git -C "$dir" rev-parse --short HEAD 2>/dev/null)
    dirty=""
    [ -n "$(git -C "$dir" status --porcelain 2>/dev/null | head -1)" ] && dirty="*"
    branch="$b$dirty"
    printf '%s' "$branch" >"$cache"
  fi
fi

# Cap branch (dirty marker included in the 20) keeping the beginning
if [ ${#branch} -gt $max ]; then
  mark=""
  case $branch in *'*') mark="*"; branch=${branch%\*};; esac
  keep=$((max - 1 - ${#mark}))
  [ ${#branch} -gt $keep ] && branch="${branch:0:$keep}…"
  branch+=$mark
fi

# Environment badge: make the dockerized session visibly different from the host one
if [ -f /.dockerenv ] || [ -n "${IS_DOCKER:-}" ]; then
  out=$(printf '\033[1;30;103m 🐳 DOCKER \033[0m ')
else
  out=$(printf '\033[2mhost\033[0m ')
fi
out+=$(printf '\033[1;%sm%s\033[0m' "$color" "$cwd")
[ -n "$branch" ] && out+=$(printf ' \033[2m│\033[0m \033[32m%s\033[0m' "$branch")
out+=$(printf ' \033[2m│ %s' "$model")

# Context usage: green <50%, yellow <80%, red above
if [ -n "$ctx" ]; then
  pct=$(printf '%.0f' "$ctx")
  if [ "$pct" -ge 80 ]; then c=31; elif [ "$pct" -ge 50 ]; then c=33; else c=32; fi
  out+=$(printf ' │ ctx \033[0m\033[%sm%s%%\033[0m\033[2m' "$c" "$pct")
fi

# Prompt cache hit ratio: green >=80%, yellow >=50%, red below; "cold" when the cache has expired
if [ -n "$chit" ]; then
  cp=$(awk -v r="$chit" 'BEGIN { printf "%.0f", r * 100 }')
  if [ "$cp" -ge 80 ]; then c=32; elif [ "$cp" -ge 50 ]; then c=33; else c=31; fi
  cold=""
  [ "$cwarm" = "false" ] && cold=$(printf ' \033[31mcold')
  out+=$(printf ' │ cache\033[0m \033[%sm%s%%%s\033[0m\033[2m' "$c" "$cp" "$cold")
fi

out+=$(printf ' │ $%.2f' "$cost")

# Plan limit used (5-hour / 7-day windows; only present for subscription logins): green <50%, yellow <80%, red above
for pair in "5h:$lim5" "7d:$lim7"; do
  [ -z "${pair#*:}" ] && continue
  lp=$(printf '%.0f' "${pair#*:}")
  if [ "$lp" -ge 80 ]; then c=31; elif [ "$lp" -ge 50 ]; then c=33; else c=32; fi
  out+=$(printf ' \033[2m│ %s\033[0m \033[%sm%s%%\033[0m\033[2m' "${pair%%:*}" "$c" "$lp")
done
out+=$'\033[0m'

printf '%s\n' "$out"
