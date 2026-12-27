#include "bridge_helper.h"

uint64_t down_scale_traffic(uint64_t value) {
    if (value > 1024ULL * 1024ULL * 1024ULL)
        return ((value * 100ULL / 1024ULL / 1024ULL / 1024ULL) & 0x3FFFFFFFULL) | (3ULL << 30u);
    if (value > 1024ULL * 1024ULL)
        return ((value * 100ULL / 1024ULL / 1024ULL) & 0x3FFFFFFFULL) | (2ULL << 30u);
    if (value > 1024ULL)
        return ((value * 100ULL / 1024ULL) & 0x3FFFFFFFULL) | (1ULL << 30u);
    return value & 0x3FFFFFFFULL;
}

