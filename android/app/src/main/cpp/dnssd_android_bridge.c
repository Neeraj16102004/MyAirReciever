#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "dnssd.h"
#include "dnssdint.h"
#include "utils.h"

/*
 * Android API 19-compatible dnssd backend for UxPlay.
 *
 * UxPlay's built-in mdnsd backend uses <ifaddrs.h> (getifaddrs/freeifaddrs),
 * which is unavailable in Android Bionic prior to API 24. This backend builds
 * the exact AirPlay/RAOP DNS-SD TXT wire records from UxPlay's dnssd_t state
 * (including its Ed25519 public key and feature flags) so both GET /info and
 * Kotlin's API 19-safe MdnsService.kt advertise identical records.
 */

#define TXT_BUF_MAX 1024

typedef struct dnssd_android_private_s {
    unsigned short raop_port;
    unsigned short airplay_port;
    int raop_registered;
    int airplay_registered;
    unsigned char raop_txt[TXT_BUF_MAX];
    int raop_txt_len;
    unsigned char airplay_txt[TXT_BUF_MAX];
    int airplay_txt_len;
} dnssd_android_private_t;

static int append_txt_entry(unsigned char *buf, int *len, const char *key, const char *val) {
    if (!val) return 0;
    size_t klen = strlen(key);
    size_t vlen = strlen(val);
    size_t total = klen + 1 + vlen;
    if (total > 255 || (*len + 1 + (int) total) > TXT_BUF_MAX) {
        return -1;
    }
    buf[(*len)++] = (unsigned char) total;
    memcpy(buf + *len, key, klen);
    *len += (int) klen;
    buf[(*len)++] = '=';
    memcpy(buf + *len, val, vlen);
    *len += (int) vlen;
    return 0;
}

static int build_raop_txt(dnssd_t *pub, dnssd_android_private_t *priv) {
    char features[24] = {0};
    const char *pw = "false";
    const char *sf = RAOP_SF;

    switch (pub->pin_pw) {
        case 1:
            pw = "true";
            sf = "0x8c";
            break;
        case 2:
        case 3:
            pw = "true";
            sf = "0x84";
            break;
        default:
            break;
    }

    snprintf(features, sizeof(features), "0x%X,0x%X", pub->features1, pub->features2);
    priv->raop_txt_len = 0;

    return append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "ch", RAOP_CH) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "cn", RAOP_CN) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "da", RAOP_DA) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "et", RAOP_ET) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "vv", RAOP_VV) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "ft", features) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "am", GLOBAL_MODEL) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "md", RAOP_MD) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "rhd", RAOP_RHD) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "pw", pw) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "sr", RAOP_SR) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "ss", RAOP_SS) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "sv", RAOP_SV) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "tp", RAOP_TP) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "txtvers", RAOP_TXTVERS) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "sf", sf) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "vs", RAOP_VS) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "vn", RAOP_VN) ||
           append_txt_entry(priv->raop_txt, &priv->raop_txt_len, "pk", pub->pk);
}

static int build_airplay_txt(dnssd_t *pub, dnssd_android_private_t *priv) {
    char device_id[3 * MAX_HWADDR_LEN];
    char features[24] = {0};

    if (utils_hwaddr_airplay(device_id, sizeof(device_id),
                             pub->hw_addr, pub->hw_addr_len) < 0) {
        return -1;
    }

    snprintf(features, sizeof(features), "0x%X,0x%X", pub->features1, pub->features2);
    priv->airplay_txt_len = 0;

    return append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "deviceid", device_id) ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "features", features) ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "pw", pub->pin_pw ? "true" : "false") ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "flags", "0x4") ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "model", GLOBAL_MODEL) ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "pk", pub->pk) ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "pi", AIRPLAY_PI) ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "srcvers", AIRPLAY_SRCVERS) ||
           append_txt_entry(priv->airplay_txt, &priv->airplay_txt_len, "vv", AIRPLAY_VV);
}

void *dnssd_private_init(dnssd_t *dnssd_public, int *error) {
    (void) dnssd_public;
    if (error) *error = DNSSD_ERROR_NOERROR;
    dnssd_android_private_t *priv =
        (dnssd_android_private_t *) calloc(1, sizeof(dnssd_android_private_t));
    if (!priv) {
        if (error) *error = DNSSD_ERROR_OUTOFMEM;
        return NULL;
    }
    return priv;
}

void dnssd_private_unregister(void *dnssd_private) {
    if (!dnssd_private) return;
    dnssd_android_private_t *priv = (dnssd_android_private_t *) dnssd_private;
    priv->raop_registered = 0;
    priv->airplay_registered = 0;
}

void dnssd_private_destroy(void *dnssd_private) {
    if (dnssd_private) {
        dnssd_private_unregister(dnssd_private);
        free(dnssd_private);
    }
}

int dnssd_register_raop(dnssd_t *dnssd_public, unsigned short port) {
    if (!dnssd_public || !dnssd_public->dnssd_private) return -1;
    dnssd_android_private_t *priv = (dnssd_android_private_t *) dnssd_public->dnssd_private;
    if (build_raop_txt(dnssd_public, priv)) return -1;
    priv->raop_port = port;
    priv->raop_registered = 1;
    return 0;
}

int dnssd_register_airplay(dnssd_t *dnssd_public, unsigned short port) {
    if (!dnssd_public || !dnssd_public->dnssd_private) return -1;
    dnssd_android_private_t *priv = (dnssd_android_private_t *) dnssd_public->dnssd_private;
    if (build_airplay_txt(dnssd_public, priv)) return -1;
    priv->airplay_port = port;
    priv->airplay_registered = 1;
    return 0;
}

void dnssd_unregister_raop(dnssd_t *dnssd_public) {
    if (!dnssd_public || !dnssd_public->dnssd_private) return;
    ((dnssd_android_private_t *) dnssd_public->dnssd_private)->raop_registered = 0;
}

void dnssd_unregister_airplay(dnssd_t *dnssd_public) {
    if (!dnssd_public || !dnssd_public->dnssd_private) return;
    ((dnssd_android_private_t *) dnssd_public->dnssd_private)->airplay_registered = 0;
}

const char *dnssd_get_raop_txt(dnssd_t *dnssd_public, int *length) {
    if (!dnssd_public || !dnssd_public->dnssd_private) {
        if (length) *length = 0;
        return "";
    }
    dnssd_android_private_t *priv = (dnssd_android_private_t *) dnssd_public->dnssd_private;
    if (length) *length = priv->raop_txt_len;
    return (const char *) priv->raop_txt;
}

const char *dnssd_get_airplay_txt(dnssd_t *dnssd_public, int *length) {
    if (!dnssd_public || !dnssd_public->dnssd_private) {
        if (length) *length = 0;
        return "";
    }
    dnssd_android_private_t *priv = (dnssd_android_private_t *) dnssd_public->dnssd_private;
    if (length) *length = priv->airplay_txt_len;
    return (const char *) priv->airplay_txt;
}

int dnssd_get_service_fd(dnssd_t *dnssd, int service) {
    (void) dnssd;
    (void) service;
    return -1;
}

int dnssd_process_service(dnssd_t *dnssd, int service) {
    (void) dnssd;
    (void) service;
    return 0;
}

void dnssd_error_text(int *error, const char *appname) {
    (void) error;
    (void) appname;
}
