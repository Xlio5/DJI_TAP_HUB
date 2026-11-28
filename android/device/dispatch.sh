#!/system/bin/sh
# RC701 root-side bootstrap. Runs from the dji_wlm injected root context.
/system/bin/touch /data/local/tmp/rcmd /data/local/tmp/rout
RCGUARD_UID=$(/system/bin/cmd package list packages -U com.tunnathub.app 2>/dev/null \
  | /system/bin/sed -n 's/.* uid:\([0-9][0-9]*\).*/\1/p')
if [ -n "$RCGUARD_UID" ]; then
  /system/bin/chown "$RCGUARD_UID:$RCGUARD_UID" /data/local/tmp/rcmd /data/local/tmp/rout
else
  /system/bin/chown 0:0 /data/local/tmp/rcmd /data/local/tmp/rout
fi
/system/bin/chmod 600 /data/local/tmp/rcmd /data/local/tmp/rout
if ! /system/bin/pgrep -f '^(/system/bin/)?sh /data/local/tmp/rloop3$' >/dev/null 2>&1; then
  nohup sh /data/local/tmp/rloop3 </dev/null >/data/local/tmp/rloop3.log 2>&1 &
fi
