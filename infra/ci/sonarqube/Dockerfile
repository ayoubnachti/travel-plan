FROM mc1arke/sonarqube-with-community-branch-plugin:26.5.0.122743-community@sha256:90423602fe7b954bd9051f507141c70e1c3fbb12d11fcf32984e1090ec959a9f

USER root

RUN set -eux; \
    password=changeit; \
    g3_alias='cn_emsign_ecc_root_ca__g3,o_emudhra_technologies_limited,ou_emsign_pki,c_in [jdk]'; \
    g3_fingerprint='86:A1:EC:BA:08:9C:4A:8D:3B:BE:27:34:C6:12:BA:34:1D:81:3E:04:3C:F9:E8:A8:62:CD:5C:57:A3:6B:BE:6B'; \
    aaa_fingerprint='D7:A7:A0:FB:5D:7E:27:31:D7:71:E9:48:4E:BC:DE:F7:1D:5F:0C:3E:0A:29:48:78:2B:C8:3E:E0:EA:69:9E:F4'; \
    g1_fingerprint='40:F6:AF:03:46:A9:9A:A1:CD:1D:55:5A:4E:9C:CE:62:C7:F9:63:46:03:EE:40:66:15:83:3D:C8:C8:D0:03:67'; \
    before="$(keytool -list -cacerts -storepass "$password" | awk '/Your keystore contains/{print $4}')"; \
    keytool -list -v -cacerts -storepass "$password" -alias "$g3_alias" | grep -F "$g3_fingerprint"; \
    keytool -delete -cacerts -storepass "$password" -alias "$g3_alias"; \
    after="$(keytool -list -cacerts -storepass "$password" | awk '/Your keystore contains/{print $4}')"; \
    test "$((before - after))" -eq 1; \
    remaining="$(keytool -list -v -cacerts -storepass "$password")"; \
    if printf '%s\n' "$remaining" | grep -qF "$g3_fingerprint"; then \
        echo "ERROR: compromised emSign ECC Root CA - G3 is still present" >&2; \
        exit 1; \
    fi; \
    if printf '%s\n' "$remaining" | grep -qF "$aaa_fingerprint"; then \
        echo "ERROR: AAA Certificate Services is still present" >&2; \
        exit 1; \
    fi; \
    printf '%s\n' "$remaining" | grep -F "$g1_fingerprint"

USER sonarqube
