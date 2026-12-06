#include "sbus.h"
#include <assert.h>
#include <string.h>
int main(void) {
    uint16_t channels[16];
    for (int i=0;i<16;i++) channels[i]=(uint16_t)(1000+i*65);
    uint8_t standard[25], custom[27];
    sbus_encode(channels, standard);
    sbus_custom_encode(channels, custom);
    assert(custom[0]==0xfc && custom[1]==0xb1 && custom[2]==22);
    assert(memcmp(standard+1,custom+3,22)==0);
    unsigned crc=0;
    for(int i=3;i<25;i++) {
        crc ^= (unsigned)custom[i]<<8;
        for(int b=0;b<8;b++) crc=((crc<<1)^((crc&0x8000)?0x1021:0))&0xffff;
    }
    assert(custom[25]==(crc>>8) && custom[26]==(crc&255));
    for(int i=0;i<16;i++) {
        unsigned value=0;
        for(int b=0;b<11;b++) {
            int bit=i*11+b;
            value |= ((custom[3+bit/8]>>(bit%8))&1)<<b;
        }
        assert(value==sbus_us_to_val(channels[i]));
    }
    return 0;
}
