#!/usr/bin/env bash
#
# Run a command as its own process group, so a cancelled job stops all of it at once.
#
# GitHub cancels a job by signalling the step's shell, then killing what is left of its children a
# few seconds later. A build that has forked compilers (clang, ld, make -j) outlives that window:
# the run shows "cancelled" while the machine keeps compiling, and on a self-hosted runner the next
# job queues behind work nobody is waiting for any more. A new process group, signalled as a group,
# gives every process in it the same signal at the same moment.
#
#   scripts/run-cancellable.sh <command> [args...]
#
# The exit status is the command's own; a job cancelled while it ran exits 130. Nothing of the
# command survives the step, whether it finished, failed or was cancelled.
set -euo pipefail

if [ "$#" -eq 0 ]; then
    echo "usage: $0 <command> [args...]" >&2
    exit 2
fi

# Job control in a script: each background job is put in a process group of its own.
set -m
"$@" &
child=$!

stopped=0
stop() {
    stopped=1
    kill -TERM -- "-$child" 2>/dev/null || true
    sleep 2
    kill -KILL -- "-$child" 2>/dev/null || true
}
trap 'stop' INT TERM HUP

status=0
while :; do
    wait "$child" || status=$?
    # A signal interrupts the wait, not the command: stop waiting once the trap has run, and keep
    # waiting while the command is alive and nothing asked it to stop.
    kill -0 "$child" 2>/dev/null || break
    [ "$stopped" -eq 1 ] && break
done

trap - INT TERM HUP
# The step is over: nothing it started is left running.
kill -TERM -- "-$child" 2>/dev/null || true
wait "$child" 2>/dev/null || true

if [ "$stopped" -eq 1 ]; then
    echo "cancelled: the build's process group has been stopped" >&2
    exit 130
fi
exit "$status"
