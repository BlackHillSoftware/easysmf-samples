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
import com.blackhillsoftware.smf.smf119.zert.ZertSummarySSHSection;
import com.blackhillsoftware.smf.smf119.zert.EncryptionAlgorithm;
import com.blackhillsoftware.smf.smf119.zert.KeyType;
import com.blackhillsoftware.smf.smf119.zert.MessageAuthAlgorithm;
import com.blackhillsoftware.smf.smf119.zert.SSHAuthMethod;
import com.blackhillsoftware.smf.smf119.zert.SSHKexMethod;
import com.blackhillsoftware.smf.smf119.zert.SSHProtocolVersion;
import com.blackhillsoftware.smf.smf119.zert.Source;

/**
 * Inventory SSH key usage from SMF 119 subtype 12 zERT summaries.
 * Each group shows the server and client keys together.
 */
public class ZertSshKeyUsage
{
    private static final String SSH_COLUMNS =
            "%-11s  %-7s%s  %-15s  %-10s  %-15s  %-10s  %-21s  %-16s  %-22s  %-22s  %s";
    private static final String SUMMARY_IP_COLUMN = "  %-39s";
    private static final String CONNECTION_COLUMNS = "    %-8s  %-8s  %-8s  %-10s  %-39s  %s%n";
    private static final String SERVER_IP_HEADING = "Server IP";
    private static final DateTimeFormatter SEEN_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SS", Locale.ROOT);
    private static final BinaryOperator<LocalDateTime> LATEST_TIME = BinaryOperator.maxBy(Comparator.naturalOrder());

    private static final Comparator<KeyAttributes> KEY_ORDER = Comparator.comparing(KeyAttributes::type)
            .thenComparingInt(KeyAttributes::length);
    private static final Comparator<Traffic> TRAFFIC_ORDER = Comparator.comparing(Traffic::encryption)
            .thenComparing(Traffic::mac)
            .thenComparing(Traffic::encryptThenMac);
    private static final Comparator<SshAttributes> SSH_ORDER = Comparator.comparing(SshAttributes::serverKey, KEY_ORDER)
            .thenComparing(SshAttributes::clientKey, Comparator.nullsFirst(KEY_ORDER))
            .thenComparing(SshAttributes::version)
            .thenComparing(SshAttributes::keyExchange)
            .thenComparing(SshAttributes::authMethod)
            .thenComparing(SshAttributes::lastAuthMethod)
            .thenComparing(SshAttributes::inbound, TRAFFIC_ORDER)
            .thenComparing(SshAttributes::outbound, TRAFFIC_ORDER)
            .thenComparing(SshAttributes::source);

    private static final Comparator<Connection> CONNECTION_ORDER = Comparator.comparing(Connection::system)
            .thenComparing(Connection::jobname)
            .thenComparing(Connection::userid)
            .thenComparing(Connection::localRole)
            .thenComparing(Connection::serverIp);

    private record KeyAttributes(String type, int length) {}

    private record Traffic(String encryption, String mac, boolean encryptThenMac) {}

    private record SshAttributes(
            String source,
            String version,
            KeyAttributes serverKey,
            KeyAttributes clientKey,
            String keyExchange,
            String authMethod,
            String lastAuthMethod,
            Traffic inbound,
            Traffic outbound) {}

    private record Connection(String system, String jobname, String userid, String localRole, String serverIp) {}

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

        Map<SshAttributes, Map<Connection, LocalDateTime>> groups = new TreeMap<>(SSH_ORDER);
        try (SmfRecordReader reader = SmfRecordReader
                .fromName(inputName)
                .include(119, 12))
        {
            for (var record : reader)
            {
                var summary = Smf119Record.from(record);
                var common = summary.zertSummaryCommonSection();
                if (common == null || !common.smf119ssSaSecProtoSsh())
                {
                    continue;
                }
                var ssh = summary.zertSummarySSHSection();
                if (ssh != null)
                {
                    addSummary(summary.system(), summary.smfDateTime(), common, ssh, groups);
                }
            }
        }

        Map<String, String> hostnames = new HashMap<>();
        Function<String, String> hostname = lookup
                ? ip -> hostnames.computeIfAbsent(ip, ZertSshKeyUsage::lookupHostname)
                : ip -> "";
        if (csv)
        {
            writeCsv(groups, hostname);
        }
        else
        {
            writeReport(groups, hostname);
            System.out.println("Finished");
        }
    }

    private static void printUsage()
    {
        System.out.println("Usage: ZertSshKeyUsage [--lookup] [--csv] <input-name>");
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

    private static void addSummary(
            String system,
            LocalDateTime recordTime,
            ZertSummaryCommonSection common,
            ZertSummarySSHSection ssh,
            Map<SshAttributes, Map<Connection, LocalDateTime>> groups)
    {
        int roleFlags = common.smf119ssSaFlags()
                & (ZertSummaryCommonSection.SMF119SS_SAClient | ZertSummaryCommonSection.SMF119SS_SAServer);
        String localRole = switch (roleFlags)
        {
            case ZertSummaryCommonSection.SMF119SS_SAClient -> "Client";
            case ZertSummaryCommonSection.SMF119SS_SAServer -> "Server";
            default -> "Unknown";
        };
        Connection connection = new Connection(
                system,
                common.smf119ssSaJobname(),
                common.smf119ssSaUserID(),
                localRole,
                common.smf119ssSaSrvIp().getHostAddress());

        KeyAttributes serverKey = new KeyAttributes(
                label(ssh.smf119ssSshSKeyTypeRawValue(), KeyType::from), ssh.smf119ssSshSKeyLen());
        int clientKeyCode = ssh.smf119ssSshCKeyTypeRawValue();
        KeyType clientKeyType = KeyType.from(clientKeyCode);
        KeyAttributes clientKey = clientKeyType == KeyType.NONE || clientKeyType == KeyType.UNKNOWN
                ? null
                : new KeyAttributes(label(clientKeyCode, KeyType::from), ssh.smf119ssSshCKeyLen());
        int lastAuthMethod = ssh.smf119ssSshAuthMethod2RawValue();
        Traffic inbound = new Traffic(
                label(ssh.smf119ssSshInEncAlgRawValue(), EncryptionAlgorithm::from),
                label(ssh.smf119ssSshInMsgAuthRawValue(), MessageAuthAlgorithm::from),
                ssh.smf119ssSshEncThenMacIn());
        Traffic outbound = new Traffic(
                label(ssh.smf119ssSshOutEncAlgRawValue(), EncryptionAlgorithm::from),
                label(ssh.smf119ssSshOutMsgAuthRawValue(), MessageAuthAlgorithm::from),
                ssh.smf119ssSshEncThenMacOut());
        SshAttributes attributes = new SshAttributes(
                label(ssh.smf119ssSshSourceRawValue(), Source::from),
                label(ssh.smf119ssSshProtVerRawValue(), SSHProtocolVersion::from),
                serverKey,
                clientKey,
                label(ssh.smf119ssSshKexMethodRawValue(), SSHKexMethod::from),
                label(ssh.smf119ssSshAuthMethodRawValue(), SSHAuthMethod::from),
                lastAuthMethod == 0 ? "" : label(lastAuthMethod, SSHAuthMethod::from),
                inbound,
                outbound);
        groups.computeIfAbsent(attributes, key -> new HashMap<>())
                .merge(connection, recordTime, LATEST_TIME);
    }

    private static String label(int rawValue, IntFunction<? extends Enum<?>> decoder)
    {
        String name = decoder.apply(rawValue).name();
        return switch (name)
        {
            case "NOT_DEFINED" -> String.format("0x%02X", rawValue);
            case "UNKNOWN" -> "Unknown";
            case "NONE" -> "None";
            default -> name;
        };
    }

    private static void writeCsv(Map<SshAttributes, Map<Connection, LocalDateTime>> groups, Function<String, String> hostname)
    {
        writeCsvRow(
                "SSH Source", "SSH Version", "Server Key", "Server Key Length", "Client Key", "Client Key Length",
                "Key Exchange", "Auth Method", "Last Auth Method", "Inbound Encryption", "Inbound MAC",
                "Inbound Encrypt-then-MAC", "Outbound Encryption", "Outbound MAC", "Outbound Encrypt-then-MAC",
                "System", "Jobname", "Userid", "Local Role", "Server IP", "Server Hostname", "Last Seen");
        for (var entry : groups.entrySet())
        {
            SshAttributes ssh = entry.getKey();
            KeyAttributes client = ssh.clientKey();
            Traffic inbound = ssh.inbound();
            Traffic outbound = ssh.outbound();
            var rows = entry.getValue()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.comparingByKey(CONNECTION_ORDER))
                    .toList();
            for (var seen : rows)
            {
                Connection row = seen.getKey();
                writeCsvRow(
                        ssh.source(), ssh.version(), ssh.serverKey().type(), ssh.serverKey().length(),
                        client == null ? "" : client.type(), client == null ? "" : client.length(),
                        ssh.keyExchange(), ssh.authMethod(), ssh.lastAuthMethod(),
                        inbound.encryption(), inbound.mac(), inbound.encryptThenMac(),
                        outbound.encryption(), outbound.mac(), outbound.encryptThenMac(),
                        row.system(), row.jobname(), row.userid(), row.localRole(), row.serverIp(),
                        hostname.apply(row.serverIp()), SEEN_TIME.format(seen.getValue()));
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

    private static void writeReport(Map<SshAttributes, Map<Connection, LocalDateTime>> groups, Function<String, String> hostname)
    {
        writeSectionHeading("SSH Key Usage Summary");
        String summaryHeadings = formatSshHeadings(String.format(SUMMARY_IP_COLUMN, SERVER_IP_HEADING));
        String summaryIpIndent = " ".repeat(summaryHeadings.indexOf(SERVER_IP_HEADING));
        System.out.println(summaryHeadings);
        for (var entry : groups.entrySet())
        {
            var serverIps = entry.getValue()
                    .keySet()
                    .stream()
                    .map(Connection::serverIp)
                    .distinct()
                    .sorted()
                    .toList();
            for (String serverIp : serverIps)
            {
                writeSshAttributes(entry.getKey(), serverIp);
                String resolvedHostname = hostname.apply(serverIp);
                if (!resolvedHostname.isEmpty())
                {
                    System.out.println(summaryIpIndent + resolvedHostname);
                }
            }
        }

        System.out.println();
        writeSectionHeading("SSH Key Usage Detail");
        String sshHeadings = formatSshHeadings("");
        String connectionHeadings = String.format(CONNECTION_COLUMNS,
                "System", "Jobname", "Userid", "Local Role", SERVER_IP_HEADING, "Last Seen");
        String detailIpIndent = " ".repeat(connectionHeadings.indexOf(SERVER_IP_HEADING));
        for (var entry : groups.entrySet())
        {
            System.out.println(sshHeadings);
            writeSshAttributes(entry.getKey(), null);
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
                System.out.format(CONNECTION_COLUMNS,
                        row.system(), row.jobname(), row.userid(), row.localRole(), row.serverIp(),
                        SEEN_TIME.format(seen.getValue()));
                String resolvedHostname = hostname.apply(row.serverIp());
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

    private static String formatSshHeadings(String ipColumn)
    {
        return String.format(SSH_COLUMNS,
                "SSH Source", "SSH Ver", ipColumn, "Server Key", "Server Len", "Client Key", "Client Len",
                "Key Exchange", "Auth Method", "Encryption", "MAC", "Encrypt-then-MAC");
    }

    private static void writeSshAttributes(SshAttributes attributes, String serverIp)
    {
        String ipColumn = serverIp == null ? "" : String.format(SUMMARY_IP_COLUMN, serverIp);
        KeyAttributes client = attributes.clientKey();
        Traffic inbound = attributes.inbound();
        Traffic outbound = attributes.outbound();
        boolean encryptionDiffers = !inbound.encryption().equals(outbound.encryption());
        boolean macDiffers = !inbound.mac().equals(outbound.mac());
        boolean encryptThenMacDiffers = inbound.encryptThenMac() != outbound.encryptThenMac();
        String inboundEncryptThenMac = inbound.encryptThenMac() ? "Yes" : "No";
        System.out.println(String.format(SSH_COLUMNS,
                attributes.source(), attributes.version(), ipColumn,
                attributes.serverKey().type(), attributes.serverKey().length(),
                client == null ? "" : client.type(), client == null ? "" : client.length(),
                attributes.keyExchange(), attributes.authMethod(),
                encryptionDiffers ? "In " + inbound.encryption() : inbound.encryption(),
                macDiffers ? "In " + inbound.mac() : inbound.mac(),
                encryptThenMacDiffers ? "In " + inboundEncryptThenMac : inboundEncryptThenMac));
        if (encryptionDiffers || macDiffers || encryptThenMacDiffers || !attributes.lastAuthMethod().isEmpty())
        {
            String continuation = " ".repeat(ipColumn.length());
            String outboundEncryptThenMac = outbound.encryptThenMac() ? "Yes" : "No";
            System.out.println(String.format(SSH_COLUMNS,
                    "", "", continuation, "", "", "", "", "", attributes.lastAuthMethod(),
                    encryptionDiffers ? "Out " + outbound.encryption() : "",
                    macDiffers ? "Out " + outbound.mac() : "",
                    encryptThenMacDiffers ? "Out " + outboundEncryptThenMac : "").stripTrailing());
        }
    }
}
