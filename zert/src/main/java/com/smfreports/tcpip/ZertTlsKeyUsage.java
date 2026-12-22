package com.smfreports.tcpip;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.IntFunction;

import com.blackhillsoftware.smf.SmfRecordReader;
import com.blackhillsoftware.smf.smf119.Smf119Record;
import com.blackhillsoftware.smf.smf119.zert.ZertSummaryCommonSection;
import com.blackhillsoftware.smf.smf119.zert.ZertSummaryTLSSection;
import com.blackhillsoftware.smf.smf119.zert.KeyType;
import com.blackhillsoftware.smf.smf119.zert.SignatureMethod;
import com.blackhillsoftware.smf.smf119.zert.Source;
import com.blackhillsoftware.smf.smf119.zert.TLSKexAlgorithm;
import com.blackhillsoftware.smf.smf119.zert.TLSNegotiatedkeyShare;
import com.blackhillsoftware.smf.smf119.values.TLSProtocolVersion;

/**
 * Inventory negotiated TLS attributes from zERT summary records (SMF 119 subtype 12).
 * Reports server and client keys separately, with an endpoint summary and job details for each.
 * Detail rows use the latest SMF summary record time for each job and endpoint in the group.
 */
public class ZertTlsKeyUsage
{
    private static final String TLS_COLUMNS =
            "%-11s  %-7s%s  %-15s  %-10s  %-19s  %-19s  %-50s  %-16s  %-13s  %s";
    private static final String ENDPOINT_COLUMNS = "  %-39s  %-11s";
    private static final String CONNECTION_COLUMNS = "    %-8s  %-8s  %-8s  %-10s  %-39s  %-11s  %s%n";
    private static final String SERVER_IP_HEADING = "Server IP";
    private static final DateTimeFormatter SEEN_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SS", Locale.ROOT);
    private static final int FTP_DATA_PORT = -1;
    private static final BinaryOperator<LocalDateTime> LATEST_TIME = BinaryOperator.maxBy(Comparator.naturalOrder());

    private static final Comparator<KeyAttributes> KEY_ORDER = Comparator.comparing(KeyAttributes::type)
            .thenComparingInt(KeyAttributes::length)
            .thenComparing(KeyAttributes::certificateSignature)
            .thenComparing(KeyAttributes::handshakeSignature);
    private static final Comparator<NegotiatedTls> NEGOTIATED_ORDER = Comparator.comparing(NegotiatedTls::version)
            .thenComparing(NegotiatedTls::cipher)
            .thenComparing(NegotiatedTls::keyExchange)
            .thenComparing(NegotiatedTls::keyShare)
            .thenComparing(NegotiatedTls::preSharedKey)
            .thenComparing(NegotiatedTls::rawPublicKey)
            .thenComparing(NegotiatedTls::source);
    private static final Comparator<TlsAttributes> TLS_ORDER = Comparator.comparing(TlsAttributes::key, KEY_ORDER)
            .thenComparing(TlsAttributes::negotiated, NEGOTIATED_ORDER);
    private static final Comparator<TlsKeys> TLS_KEYS_ORDER = Comparator.comparing(TlsKeys::server, TLS_ORDER)
            .thenComparing(TlsKeys::client, Comparator.nullsFirst(KEY_ORDER));
    private static final Comparator<ServerEndpoint> ENDPOINT_ORDER = Comparator.comparing(ServerEndpoint::ip)
            .thenComparingInt(ServerEndpoint::portStart)
            .thenComparingInt(ServerEndpoint::portEnd);

    private static final Comparator<Connection> CONNECTION_ORDER = Comparator.comparing(Connection::system)
            .thenComparing(Connection::jobname)
            .thenComparing(Connection::userid)
            .thenComparing(Connection::localRole)
            .thenComparing(Connection::server, ENDPOINT_ORDER);

    private record KeyAttributes(String type, int length, String certificateSignature, String handshakeSignature) {}

    private record NegotiatedTls(
            String version,
            String cipher,
            String keyExchange,
            String keyShare,
            boolean preSharedKey,
            boolean rawPublicKey,
            String source) {}

    private record TlsAttributes(KeyAttributes key, NegotiatedTls negotiated) {}

    private record TlsKeys(TlsAttributes server, KeyAttributes client) {}

    private record Observation(TlsKeys keys, Connection connection) {}

    private record ServerEndpoint(String ip, int portStart, int portEnd)
    {
        String portLabel()
        {
            if (portStart == FTP_DATA_PORT)
            {
                return "FTP DATA";
            }
            return portStart == portEnd ? Integer.toString(portStart) : portStart + "-" + portEnd;
        }
    }

    private record Connection(
            String system,
            String jobname,
            String userid,
            String localRole,
            ServerEndpoint server) {}

    public static void main(String[] args) throws IOException
    {
        String inputName = null;
        boolean lookup = false;
        boolean csv = false;
        for (String arg : args)
        {
            if ("--lookup".equals(arg))
            {
                lookup = true;
            }
            else if ("--csv".equals(arg))
            {
                csv = true;
            }
            else if (inputName == null)
            {
                inputName = arg;
            }
            else
            {
                printUsage();
                return;
            }
        }
        if (inputName == null)
        {
            printUsage();
            return;
        }
        if (lookup)
        {
            System.err.println("Warning: Reverse DNS lookups may be slow.");
        }

        Map<TlsAttributes, Map<Connection, LocalDateTime>> serverGroups = new TreeMap<>(TLS_ORDER);
        Map<TlsAttributes, Map<Connection, LocalDateTime>> clientGroups = new TreeMap<>(TLS_ORDER);
        Map<TlsKeys, Map<Connection, LocalDateTime>> csvGroups = new TreeMap<>(TLS_KEYS_ORDER);
        try (SmfRecordReader reader = SmfRecordReader
                .fromName(inputName)
                .include(119, 12))
        {
            for (var record : reader)
            {
                var summary = Smf119Record.from(record);
                var common = summary.zertSummaryCommonSection();
                if (common == null || !common.smf119ssSaSecProtoTls())
                {
                    continue;
                }
                var tls = summary.zertSummaryTLSSection();
                if (tls != null)
                {
                    var observation = readObservation(summary.system(), common, tls);
                    var recordTime = summary.smfDateTime();
                    if (csv)
                    {
                        csvGroups.computeIfAbsent(observation.keys(), key -> new HashMap<>())
                                .merge(observation.connection(), recordTime, LATEST_TIME);
                    }
                    else
                    {
                        addTextSummary(observation, recordTime, serverGroups, clientGroups);
                    }
                }
            }
        }
        Map<String, String> hostnames = new HashMap<>();
        Function<String, String> hostname = lookup
                ? ip -> hostnames.computeIfAbsent(ip, ZertTlsKeyUsage::lookupHostname)
                : ip -> "";
        if (csv)
        {
            writeCsv(csvGroups, hostname);
        }
        else
        {
            writeReport("Server", serverGroups, hostname);
            System.out.println();
            writeReport("Client", clientGroups, hostname);
            System.out.println("Finished");
        }
    }

    private static void printUsage()
    {
        System.out.println("Usage: ZertTlsKeyUsage [--lookup] [--csv] <input-name>");
        System.out.println("<input-name> can be filename, //DD:DDNAME or //'DATASET.NAME'");
        System.out.println("--lookup shows the hostname beneath each server IP when it resolves");
        System.out.println("--csv writes a header and the latest observation for each distinct entry as CSV");
    }

    private static String lookupHostname(String ip)
    {
        try
        {
            InetAddress address = InetAddress.getByName(ip);
            String hostname = address.getCanonicalHostName();
            return hostname.equals(address.getHostAddress()) ? "" : hostname;
        }
        catch (UnknownHostException e)
        {
            return "";
        }
    }

    private static Observation readObservation(String system, ZertSummaryCommonSection common, ZertSummaryTLSSection tls)
    {
        int roleFlags = common.smf119ssSaFlags()
                & (ZertSummaryCommonSection.SMF119SS_SAClient | ZertSummaryCommonSection.SMF119SS_SAServer);
        String localRole = switch (roleFlags)
        {
            case ZertSummaryCommonSection.SMF119SS_SAClient -> "Client";
            case ZertSummaryCommonSection.SMF119SS_SAServer -> "Server";
            default -> "Unknown";
        };
        String userid = common.smf119ssSaUserID();
        boolean ftpData = "*FTPUSR*".equals(userid);
        ServerEndpoint server = new ServerEndpoint(
                common.smf119ssSaSrvIp().getHostAddress(),
                ftpData ? FTP_DATA_PORT : common.smf119ssSaSrvPortStart(),
                ftpData ? FTP_DATA_PORT : common.smf119ssSaSrvPortEnd());
        Connection connection = new Connection(
                system,
                common.smf119ssSaJobname(),
                userid,
                localRole,
                server);
        NegotiatedTls negotiated = new NegotiatedTls(
                label(tls.smf119ssTlsProtVerRawValue(), TLSProtocolVersion::from),
                tls.smf119ssTlsNegCipher(),
                label(tls.smf119ssTlsCSKexAlgRawValue(), TLSKexAlgorithm::from),
                label(tls.smf119ssTlsNegKeyShareRawValue(), TLSNegotiatedkeyShare::from),
                tls.smf119ssTlsPresharedKeyAuth(),
                tls.smf119ssTlsRawPublicKeyAuth(),
                label(tls.smf119ssTlsSourceRawValue(), Source::from));
        KeyAttributes serverKey = new KeyAttributes(
                label(tls.smf119ssTlsSCertKeyTypeRawValue(), KeyType::from),
                tls.smf119ssTlsSCertKeyLen(),
                label(tls.smf119ssTlsSCertSignatureMethodRawValue(), SignatureMethod::from),
                label(tls.smf119ssTlsServerHsSigMethodRawValue(), SignatureMethod::from));
        int clientKeyTypeCode = tls.smf119ssTlsCCertKeyTypeRawValue();
        KeyType clientKeyType = KeyType.from(clientKeyTypeCode);
        KeyAttributes clientKey = null;
        if (clientKeyType != KeyType.NONE && clientKeyType != KeyType.UNKNOWN)
        {
            clientKey = new KeyAttributes(
                    label(clientKeyTypeCode, KeyType::from),
                    tls.smf119ssTlsCCertKeyLen(),
                    label(tls.smf119ssTlsCCertSignatureMethodRawValue(), SignatureMethod::from),
                    label(tls.smf119ssTlsClientHsSigMethodRawValue(), SignatureMethod::from));
        }
        return new Observation(new TlsKeys(new TlsAttributes(serverKey, negotiated), clientKey), connection);
    }

    private static void addTextSummary(
            Observation observation,
            LocalDateTime recordTime,
            Map<TlsAttributes, Map<Connection, LocalDateTime>> serverGroups,
            Map<TlsAttributes, Map<Connection, LocalDateTime>> clientGroups)
    {
        TlsKeys keys = observation.keys();
        serverGroups.computeIfAbsent(keys.server(), key -> new HashMap<>())
                .merge(observation.connection(), recordTime, LATEST_TIME);
        if (keys.client() != null)
        {
            var client = new TlsAttributes(keys.client(), keys.server().negotiated());
            clientGroups.computeIfAbsent(client, key -> new HashMap<>())
                    .merge(observation.connection(), recordTime, LATEST_TIME);
        }
    }

    private static String label(int rawValue, IntFunction<? extends Enum<?>> decoder)
    {
        // Older EasySMF versions can decode several distinct codes as NOT_DEFINED.
        String name = decoder.apply(rawValue).name();
        return switch (name)
        {
            case "NOT_DEFINED" -> String.format("0x%02X", rawValue);
            case "UNKNOWN" -> "Unknown";
            case "NONE" -> "None";
            default -> name;
        };
    }

    private static void writeCsv(Map<TlsKeys, Map<Connection, LocalDateTime>> groups, Function<String, String> hostname)
    {
        writeCsvRow(
                "TLS Source", "TLS Version", "Cipher", "Key Exchange", "Key Share", "Pre-Shared Key", "Raw Public Key",
                "Server Key", "Server Key Length", "Server Cert Signature", "Server Handshake Signature",
                "Client Key", "Client Key Length", "Client Cert Signature", "Client Handshake Signature",
                "System", "Jobname", "Userid", "Local Role", "Server IP", "Server Hostname", "Server Port", "Last Seen");
        for (var entry : groups.entrySet())
        {
            TlsKeys keys = entry.getKey();
            KeyAttributes serverKey = keys.server().key();
            KeyAttributes clientKey = keys.client();
            NegotiatedTls tls = keys.server().negotiated();
            var rows = entry.getValue()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.comparingByKey(CONNECTION_ORDER))
                    .toList();
            for (var seen : rows)
            {
                Connection row = seen.getKey();
                ServerEndpoint server = row.server();
                writeCsvRow(
                        tls.source(), tls.version(), tls.cipher(), tls.keyExchange(), tls.keyShare(),
                        tls.preSharedKey(), tls.rawPublicKey(),
                        serverKey.type(), serverKey.length(), serverKey.certificateSignature(), serverKey.handshakeSignature(),
                        clientKey == null ? "" : clientKey.type(), clientKey == null ? "" : clientKey.length(),
                        clientKey == null ? "" : clientKey.certificateSignature(),
                        clientKey == null ? "" : clientKey.handshakeSignature(),
                        row.system(), row.jobname(), row.userid(), row.localRole(),
                        server.ip(), hostname.apply(server.ip()), server.portLabel(), SEEN_TIME.format(seen.getValue()));
            }
        }
    }

    private static void writeCsvRow(Object... fields)
    {
        StringJoiner row = new StringJoiner(",");
        for (Object field : fields)
        {
            String value = field.toString();
            if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                    || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)
            {
                value = '"' + value.replace("\"", "\"\"") + '"';
            }
            row.add(value);
        }
        System.out.println(row);
    }

    private static void writeReport(
            String side, Map<TlsAttributes, Map<Connection, LocalDateTime>> groups, Function<String, String> hostname)
    {
        writeSectionHeading(side + " Key Usage Summary");
        String endpointHeadings = String.format(ENDPOINT_COLUMNS, SERVER_IP_HEADING, "Server Port");
        String summaryHeadings = formatTlsHeadings(endpointHeadings);
        String summaryIpIndent = " ".repeat(summaryHeadings.indexOf(SERVER_IP_HEADING));
        System.out.println(summaryHeadings);
        for (var entry : groups.entrySet())
        {
            var endpoints = entry.getValue()
                    .keySet()
                    .stream()
                    .map(Connection::server)
                    .distinct()
                    .sorted(ENDPOINT_ORDER)
                    .toList();
            for (ServerEndpoint endpoint : endpoints)
            {
                String endpointColumns = String.format(ENDPOINT_COLUMNS, endpoint.ip(), endpoint.portLabel());
                System.out.println(formatTlsAttributes(entry.getKey(), endpointColumns));
                String resolvedHostname = hostname.apply(endpoint.ip());
                if (!resolvedHostname.isEmpty())
                {
                    System.out.println(summaryIpIndent + resolvedHostname);
                }
            }
        }

        System.out.println();
        writeSectionHeading(side + " Key Usage Detail");
        String tlsHeadings = formatTlsHeadings("");
        String connectionHeadings = String.format(CONNECTION_COLUMNS,
                "System", "Jobname", "Userid", "Local Role", SERVER_IP_HEADING, "Server Port", "Last Seen");
        String detailIpIndent = " ".repeat(connectionHeadings.indexOf(SERVER_IP_HEADING));

        for (var entry : groups.entrySet())
        {
            System.out.println(tlsHeadings);
            System.out.println(formatTlsAttributes(entry.getKey(), ""));
            System.out.println();
            System.out.print(connectionHeadings);
            var rows = entry.getValue()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.comparingByKey(CONNECTION_ORDER))
                    .toList();
            for (var seen : rows)
            {
                Connection row = seen.getKey();
                ServerEndpoint server = row.server();
                System.out.format(CONNECTION_COLUMNS,
                        row.system(), row.jobname(), row.userid(), row.localRole(), server.ip(), server.portLabel(),
                        SEEN_TIME.format(seen.getValue()));
                String resolvedHostname = hostname.apply(server.ip());
                if (!resolvedHostname.isEmpty())
                {
                    System.out.println(detailIpIndent + resolvedHostname);
                }
            }
            System.out.println();
        }
    }

    private static void writeSectionHeading(String heading)
    {
        System.out.println(heading);
        System.out.println("-".repeat(heading.length()));
    }

    private static String formatTlsHeadings(String endpointColumns)
    {
        return String.format(TLS_COLUMNS,
                "TLS Source", "TLS Ver", endpointColumns,
                "Key Type", "Key Len", "Cert Sig", "Handshake Sig",
                "Cipher", "Key Exchange", "Key Share", "Auth Flags");
    }

    private static String formatTlsAttributes(TlsAttributes attributes, String endpointColumns)
    {
        KeyAttributes key = attributes.key();
        NegotiatedTls tls = attributes.negotiated();
        String authFlags = tls.preSharedKey() ? "PSK" : "";
        if (tls.rawPublicKey())
        {
            authFlags = authFlags.isEmpty() ? "Raw Key" : authFlags + ", Raw Key";
        }
        return String.format(TLS_COLUMNS,
                tls.source(), tls.version(), endpointColumns, key.type(), key.length(),
                key.certificateSignature(), key.handshakeSignature(), tls.cipher(),
                tls.keyExchange(), tls.keyShare(), authFlags);
    }
}
