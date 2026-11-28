#!/system/bin/sh
TOYBOX=/mnt/dji_persist/.sup/toybox
DRIVER=/sys/bus/platform/drivers/dji-devices
DEVICE=$DRIVER/soc:dji_devices
GPIO=/sys/class/gpio/gpio353

write_value() {
  "$TOYBOX" printf %s "$2" | "$TOYBOX" dd "of=$1" >/dev/null 2>&1
}

status() {
  if [ -e "$GPIO" ]; then
    exported=true
    direction=$("$TOYBOX" cat "$GPIO/direction" 2>/dev/null)
    value=$("$TOYBOX" cat "$GPIO/value" 2>/dev/null)
  else
    exported=false
    direction=
    value=
  fi
  if [ -e "$DEVICE" ]; then bound=true; else bound=false; fi
  echo "gpioExported=$exported, direction=$direction, value=$value, driverBound=$bound"
}

case "$1" in
  disable)
    write_value "$DRIVER/unbind" soc:dji_devices || true
    write_value /sys/class/gpio/export 353 || true
    write_value "$GPIO/direction" out || true
    write_value "$GPIO/value" 0 || true
    status
    [ -e "$GPIO" ] && [ "$("$TOYBOX" cat "$GPIO/value" 2>/dev/null)" = 0 ] && [ ! -e "$DEVICE" ]
    ;;
  enable)
    if [ -e "$GPIO" ]; then
      write_value "$GPIO/value" 1 || true
      write_value /sys/class/gpio/unexport 353 || true
    fi
    write_value "$DRIVER/bind" soc:dji_devices || true
    status
    [ -e "$DEVICE" ]
    ;;
  status)
    status
    ;;
  *)
    echo "usage: $0 enable|disable|status" >&2
    exit 2
    ;;
esac
