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

import com.blackhillsoftware.smf.SmfRecordReader;
import com.blackhillsoftware.smf.smf119.Smf119Record;
import com.blackhillsoftware.smf.smf119.zert.ZertSummaryCommonSection;
import com.blackhillsoftware.smf.smf119.zert.IPProtocol;

/**
 * Inventory SMF 119 subtype 12 observations classified by zERT as having no recognized cryptographic protection.
 * This includes traffic protected in ways that zERT does not recognize.
 * Observations with a loopback address at either endpoint are excluded.
 */
public class ZertNoRecognizedSecurity
{
    private static final String ENDPOINT_COLUMNS = "%-10s  %-39s  %s%n";
    private static final String JOB_COLUMNS = "    %-8s  %-8s  %-8s  %-10s  %-39s  %s%n";
    private static final String SERVER_IP_HEADING = "Server/Peer IP";
    private static final String CLIENT_IP_HEADING = "Client/Peer IP";
    private static final int FTP_DATA_PORT = -1;
    private static final DateTimeFormatter SEEN_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SS", Locale.ROOT);
    private static final BinaryOperator<LocalDateTime> LATEST_TIME = BinaryOperator.maxBy(Comparator.naturalOrder());

    private static final Comparator<Endpoint> ENDPOINT_ORDER = Comparator.comparing(Endpoint::protocol)
            .thenComparing(Endpoint::ip)
            .thenComparingInt(Endpoint::portStart)
            .thenComparingInt(Endpoint::portEnd);
    private static final Comparator<Job> JOB_ORDER = Comparator.comparing(Job::system)
            .thenComparing(Job::jobname)
            .thenComparing(Job::userid)
            .thenComparing(Job::localRole)
            .thenComparing(Job::clientIp);

    private record Endpoint(String protocol, String ip, int portStart, int portEnd)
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

    private record Job(String system, String jobname, String userid, String localRole, String clientIp) {}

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

        Map<Endpoint, Map<Job, LocalDateTime>> groups = new TreeMap<>(ENDPOINT_ORDER);
        try (SmfRecordReader reader = SmfRecordReader
                .fromName(inputName)
                .include(119, 12))
        {
            for (var record : reader)
            {
                var summary = Smf119Record.from(record);
                var common = summary.zertSummaryCommonSection();
                if (common != null && common.smf119ssSASecProtoNone())
                {
                    addSummary(summary.system(), summary.smfDateTime(), common, groups);
                }
            }
        }

        Map<String, String> hostnames = new HashMap<>();
        Function<String, String> hostname = lookup
                ? ip -> hostnames.computeIfAbsent(ip, ZertNoRecognizedSecurity::lookupHostname)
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
        System.out.println("Usage: ZertNoRecognizedSecurity [--lookup] [--csv] <input-name>");
        System.out.println("<input-name> can be filename, //DD:DDNAME or //'DATASET.NAME'");
        System.out.println("--lookup shows resolved hostnames beneath the reported IP addresses");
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
            Map<Endpoint, Map<Job, LocalDateTime>> groups)
    {
        InetAddress serverIp = common.smf119ssSaSrvIp();
        InetAddress clientIp = common.smf119ssSaCltIp();
        if (serverIp.isLoopbackAddress() || clientIp.isLoopbackAddress())
        {
            return;
        }

        IPProtocol protocol = common.smf119ssSaIpProto();
        boolean eePeer = common.smf119ssSaEEConn();
        String protocolLabel = switch (protocol)
        {
            case TCP -> "TCP";
            case UDP -> eePeer ? "UDP (EE)" : "UDP";
            case NOT_DEFINED -> String.format("0x%02X", common.smf119ssSaIpProtoRawValue());
        };
        String localRole = eePeer ? "EE Peer" : "Unknown";
        if (protocol == IPProtocol.TCP)
        {
            int roleFlags = common.smf119ssSaFlags()
                    & (ZertSummaryCommonSection.SMF119SS_SAClient | ZertSummaryCommonSection.SMF119SS_SAServer);
            localRole = switch (roleFlags)
            {
                case ZertSummaryCommonSection.SMF119SS_SAClient -> "Client";
                case ZertSummaryCommonSection.SMF119SS_SAServer -> "Server";
                default -> "Unknown";
            };
        }
        String userid = common.smf119ssSaUserID();
        boolean ftpData = "*FTPUSR*".equals(userid);
        Endpoint endpoint = new Endpoint(
                protocolLabel,
                serverIp.getHostAddress(),
                ftpData ? FTP_DATA_PORT : common.smf119ssSaSrvPortStart(),
                ftpData ? FTP_DATA_PORT : common.smf119ssSaSrvPortEnd());
        Job job = new Job(system, common.smf119ssSaJobname(), userid, localRole, clientIp.getHostAddress());
        groups.computeIfAbsent(endpoint, key -> new HashMap<>())
                .merge(job, recordTime, LATEST_TIME);
    }

    private static void writeCsv(Map<Endpoint, Map<Job, LocalDateTime>> groups, Function<String, String> hostname)
    {
        writeCsvRow(
                "Protocol", "Server/Peer IP", "Server/Peer Hostname", "Server/Peer Port",
                "System", "Jobname", "Userid", "Local Role", "Client/Peer IP", "Client/Peer Hostname", "Last Seen");
        for (var entry : groups.entrySet())
        {
            Endpoint endpoint = entry.getKey();
            String serverHostname = hostname.apply(endpoint.ip());
            var jobs = entry.getValue()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.comparingByKey(JOB_ORDER))
                    .toList();
            for (var seen : jobs)
            {
                Job job = seen.getKey();
                writeCsvRow(
                        endpoint.protocol(), endpoint.ip(), serverHostname, endpoint.portLabel(),
                        job.system(), job.jobname(), job.userid(), job.localRole(),
                        job.clientIp(), hostname.apply(job.clientIp()), SEEN_TIME.format(seen.getValue()));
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

    private static void writeReport(Map<Endpoint, Map<Job, LocalDateTime>> groups, Function<String, String> hostname)
    {
        String endpointHeadings = String.format(ENDPOINT_COLUMNS, "Protocol", SERVER_IP_HEADING, "Server/Peer Port");
        String serverIpIndent = " ".repeat(endpointHeadings.indexOf(SERVER_IP_HEADING));
        writeSectionHeading("No Recognized Security Summary");
        System.out.print(endpointHeadings);
        for (Endpoint endpoint : groups.keySet())
        {
            writeEndpoint(endpoint, hostname, serverIpIndent);
        }

        System.out.println();
        writeSectionHeading("No Recognized Security Detail");
        String jobHeadings = String.format(JOB_COLUMNS, "System", "Jobname", "Userid", "Local Role", CLIENT_IP_HEADING, "Last Seen");
        String clientIpIndent = " ".repeat(jobHeadings.indexOf(CLIENT_IP_HEADING));
        for (var entry : groups.entrySet())
        {
            System.out.print(endpointHeadings);
            writeEndpoint(entry.getKey(), hostname, serverIpIndent);
            System.out.println();
            System.out.print(jobHeadings);
            var jobs = entry.getValue()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.comparingByKey(JOB_ORDER))
                    .toList();
            for (var seen : jobs)
            {
                Job job = seen.getKey();
                System.out.format(JOB_COLUMNS,
                        job.system(), job.jobname(), job.userid(), job.localRole(), job.clientIp(), SEEN_TIME.format(seen.getValue()));
                String resolvedHostname = hostname.apply(job.clientIp());
                if (!resolvedHostname.isEmpty())
                {
                    System.out.println(clientIpIndent + resolvedHostname);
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

    private static void writeEndpoint(Endpoint endpoint, Function<String, String> hostname, String ipIndent)
    {
        System.out.format(ENDPOINT_COLUMNS, endpoint.protocol(), endpoint.ip(), endpoint.portLabel());
        String resolvedHostname = hostname.apply(endpoint.ip());
        if (!resolvedHostname.isEmpty())
        {
            System.out.println(ipIndent + resolvedHostname);
        }
    }
}
