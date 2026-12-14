# مفاتيح التوقيع / Signing keys

## sakinah-upload-1.3.6.jks

Upload key for **Google Play** (`com.sakinah.quran`, first bundle: versionCode 19,
versionName 1.3.6). Keep this file: every future Play upload must be signed with
it, or the upload key has to be reset in Play Console.

- Type: PKCS12, alias `sakinah`, RSA 2048, valid 10,000 days
- Certificate SHA-256: `D7:68:B2:40:E9:AF:19:87:AE:0D:9E:CA:F2:55:C0:17:C4:18:59:85:A7:20:2B:A7:5B:F2:C9:7D:DE:11:90:8C`
- The password is **not** in this repository. It is kept in the owner's password
  vault (entry: `Sakinah Play upload keystore 1.3.6 (key)`).

The file is encrypted with that password. It is published here as a backup so the
key cannot be lost again; anyone who downloads it still needs the password.
If the password is ever exposed, stop using this key and reset the upload key in
Play Console (App integrity → upload key reset).

## الأداة

`android/build-aab.sh` builds the Play bundle and signs it with this key:

```bash
SAKINAH_AAB_KEYSTORE=keys/sakinah-upload-1.3.6.jks \
SAKINAH_AAB_PASS_FILE=/path/to/password-file \
./android/build-aab.sh
```

Note: the sideload APK published on the site (1.3.5 and earlier) was signed with an
older key that no longer exists. This key is for Play uploads only.
