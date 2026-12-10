# zERT Reports

These samples report on z/OS Encryption Readiness Technology (zERT) data in SMF type 119. 

| Description | Source |
|-------------|--------|
| Convert zERT detail records (subtype 11) to JSON. | [ZertDetailToJson.java](src/main/java/com/smfreports/tcpip/ZertDetailToJson.java) |
| Convert zERT summary records (subtype 12) to JSON. | [ZertSummaryToJson.java](src/main/java/com/smfreports/tcpip/ZertSummaryToJson.java) |
| List certificates used, certificate expiry date and the last time each certificate was used by job name from zERT detail records. | [ZertCertificatesByJobname.java](src/main/java/com/smfreports/tcpip/ZertCertificatesByJobname.java) |
| List outbound TLS connections by job name from zERT summary records, with program names from SMF type 30. | [ZertTlsConnectionsByJobname.java](src/main/java/com/smfreports/tcpip/ZertTlsConnectionsByJobname.java) |
| Summarize TLS key information from zERT summary records. Shows TLS cipher suite, key types and lengths and handshake methods. Use `--lookup` to show resolved server hostnames (can be slow). Use `--csv` to write CSV format output. | [ZertTlsKeyUsage.java](src/main/java/com/smfreports/tcpip/ZertTlsKeyUsage.java) |
| Summarize SSH server and client key information from zERT summary records. Use `--lookup` to show resolved server hostnames (can be slow). Use `--csv` to write CSV format output. | [ZertSshKeyUsage.java](src/main/java/com/smfreports/tcpip/ZertSshKeyUsage.java) |
| Summarize IKE and IPsec key information from zERT summary records. Use `--lookup` to show resolved hostnames (can be slow). Use `--csv` to write output in CSV format. | [ZertIpsecKeyUsage.java](src/main/java/com/smfreports/tcpip/ZertIpsecKeyUsage.java) |
| List endpoints and jobs for connections with no recognized cryptographic protection in zERT summary records. Use `--lookup` to show resolved hostnames (can be slow). Use `--csv` to write output in CSV format. | [ZertNoRecognizedSecurity.java](src/main/java/com/smfreports/tcpip/ZertNoRecognizedSecurity.java) |

Build using Maven:

```sh
mvn -f zert/pom.xml clean package
```

Maven writes the report JAR to `zert/target` and copies runtime dependencies to `zert/target/lib`. Eg. run the TLS key usage report with a file containing zERT summary records (SMF type 119 subtype 12):

```sh
java -cp 'zert/target/*:zert/target/lib/*' com.smfreports.tcpip.ZertTlsKeyUsage smfdata.smf
```

On Windows, use a semicolon between the two classpath entries and surround the classpath with double quotes.
