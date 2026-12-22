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
import com.blackhillsoftware.smf.smf119.zert.ZertSummaryIPSecSection;
import com.blackhillsoftware.smf.smf119.zert.EncryptionAlgorithm;
import com.blackhillsoftware.smf.smf119.zert.IPSecAuthMethod;
import com.blackhillsoftware.smf.smf119.zert.IPSecAuthProto;
import com.blackhillsoftware.smf.smf119.zert.IPSecDHGroup;
import com.blackhillsoftware.smf.smf119.zert.IPSecEncapsulationMode;
import com.blackhillsoftware.smf.smf119.zert.IPSecPseudoRandFunc;
import com.blackhillsoftware.smf.smf119.zert.KeyType;
import com.blackhillsoftware.smf.smf119.zert.MessageAuthAlgorithm;
import com.blackhillsoftware.smf.smf119.zert.SignatureMethod;

/**
 * Inventory IPsec key usage from SMF 119 subtype 12 zERT summaries.
 * Groups identify a tunnel and its cryptographic settings, with the latest observation for each job.
 */
public class ZertIpsecKeyUsage
{
    private static final String TUNNEL_COLUMNS =
            "%-7s  %-39s  %-39s  %-8s  %-13s  %-17s  %-17s  %-11s  %-9s  %-17s  %-17s  %-9s";
    private static final String PEER_COLUMNS = "  %-20s  %-22s  %-12s  %s";
    private static final String JOB_COLUMNS = "    %-8s  %-8s  %-8s  %s%n";
    private static final String LOCAL_TUNNEL_IP = "Local Tunnel IP";
    private static final String REMOTE_TUNNEL_IP = "Remote Tunnel IP";
    private static final DateTimeFormatter SEEN_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SS", Locale.ROOT);
    private static final BinaryOperator<LocalDateTime> LATEST_TIME = BinaryOperator.maxBy(Comparator.naturalOrder());

    private static final Comparator<IkeSettings> IKE_ORDER = Comparator.comparingInt(IkeSettings::majorVersion)
            .thenComparingInt(IkeSettings::minorVersion)
            .thenComparing(IkeSettings::dhGroup)
            .thenComparing(IkeSettings::prf)
            .thenComparing(IkeSettings::encryption)
            .thenComparing(IkeSettings::integrity);
    private static final Comparator<Protection> PROTECTION_ORDER = Comparator.comparing(Protection::protocol)
            .thenComparing(Protection::mode)
            .thenComparing(Protection::encryption)
            .thenComparing(Protection::integrity)
            .thenComparing(Protection::pfsGroup);
    private static final Comparator<Peer> PEER_ORDER = Comparator.comparing(Peer::authMethod)
            .thenComparing(Peer::keyType)
            .thenComparingInt(Peer::keyLength)
            .thenComparing(Peer::signature);
    private static final Comparator<Tunnel> TUNNEL_ORDER = Comparator.comparing(Tunnel::localIp)
            .thenComparing(Tunnel::remoteIp)
            .thenComparing(Tunnel::ike, IKE_ORDER)
            .thenComparing(Tunnel::protection, PROTECTION_ORDER)
            .thenComparing(Tunnel::localPeer, PEER_ORDER)
            .thenComparing(Tunnel::remotePeer, PEER_ORDER);
    private static final Comparator<Job> JOB_ORDER = Comparator.comparing(Job::system)
            .thenComparing(Job::jobname)
            .thenComparing(Job::userid);

    private record IkeSettings(
            int majorVersion,
            int minorVersion,
            String dhGroup,
            String prf,
            String encryption,
            String integrity)
    {
        String version()
        {
            return majorVersion == 0 && minorVersion == 0 ? "Unknown" : majorVersion + "." + minorVersion;
        }
    }

    private record Protection(String protocol, String mode, String encryption, String integrity, String pfsGroup) {}

    private record Peer(String authMethod, String keyType, int keyLength, String signature) {}

    private record Tunnel(
            String localIp,
            String remoteIp,
            IkeSettings ike,
            Protection protection,
            Peer localPeer,
            Peer remotePeer) {}

    private record Job(String system, String jobname, String userid) {}

    private record PeerColumn(String first, String second)
    {
        static PeerColumn of(String local, String remote)
        {
            if (local.equals(remote))
            {
                return new PeerColumn(local, "");
            }
            return new PeerColumn(local.isEmpty() ? "" : "Local " + local, remote.isEmpty() ? "" : "Remote " + remote);
        }
    }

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

        Map<Tunnel, Map<Job, LocalDateTime>> groups = new TreeMap<>(TUNNEL_ORDER);
        try (SmfRecordReader reader = SmfRecordReader
                .fromName(inputName)
                .include(119, 12))
        {
            for (var record : reader)
            {
                var summary = Smf119Record.from(record);
                var common = summary.zertSummaryCommonSection();
                if (common == null || !common.smf119ssSaSecProtoIPSec())
                {
                    continue;
                }
                var ipsec = summary.zertSummaryIPSecSection();
                if (ipsec != null)
                {
                    addSummary(summary.system(), summary.smfDateTime(), common, ipsec, groups);
                }
            }
        }

        Map<String, String> hostnames = new HashMap<>();
        Function<String, String> hostname = lookup
                ? ip -> hostnames.computeIfAbsent(ip, ZertIpsecKeyUsage::lookupHostname)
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
        System.out.println("Usage: ZertIpsecKeyUsage [--lookup] [--csv] <input-name>");
        System.out.println("<input-name> can be filename, //DD:DDNAME or //'DATASET.NAME'");
        System.out.println("--lookup shows resolved hostnames beneath the tunnel IPs");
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
            ZertSummaryIPSecSection ipsec,
            Map<Tunnel, Map<Job, LocalDateTime>> groups)
    {
        IkeSettings ike = new IkeSettings(
                ipsec.smf119ssIPSecIkeMajVer() & 0x0F,
                ipsec.smf119ssIPSecIkeMinVer() & 0x0F,
                label(ipsec.smf119ssIPSecIkeTunDHGroupRawValue(), IPSecDHGroup::from),
                label(ipsec.smf119ssIPSecIkeTunPseudoRandFuncRawValue(), IPSecPseudoRandFunc::from),
                label(ipsec.smf119ssIPSecIkeTunEncAlgRawValue(), EncryptionAlgorithm::from),
                label(ipsec.smf119ssIPSecIkeTunAuthAlgRawValue(), MessageAuthAlgorithm::from));
        Protection protection = new Protection(
                label(ipsec.smf119ssIPSecAuthProtoRawValue(), IPSecAuthProto::from),
                label(ipsec.smf119ssIPSecEncapModeRawValue(), IPSecEncapsulationMode::from),
                label(ipsec.smf119ssIPSecEncAlgRawValue(), EncryptionAlgorithm::from),
                label(ipsec.smf119ssIPSecAuthAlgRawValue(), MessageAuthAlgorithm::from),
                label(ipsec.smf119ssIPSecPfsGroupRawValue(), IPSecDHGroup::from));
        Peer localPeer = peer(
                ipsec.smf119ssIPSecIkeTunLclAuthMethRawValue(),
                ipsec.smf119ssIPSecLclCertKeyTypeRawValue(),
                ipsec.smf119ssIPSecLclCertKeyLen(),
                ipsec.smf119ssIPSecLclCertSignMethRawValue());
        Peer remotePeer = peer(
                ipsec.smf119ssIPSecIkeTunRmtAuthMethRawValue(),
                ipsec.smf119ssIPSecRmtCertKeyTypeRawValue(),
                ipsec.smf119ssIPSecRmtCertKeyLen(),
                ipsec.smf119ssIPSecRmtCertSignMethRawValue());
        Tunnel tunnel = new Tunnel(
                tunnelIp(ipsec.smf119ssIPSecIkeTunLclEndpt()),
                tunnelIp(ipsec.smf119ssIPSecIkeTunRmtEndpt()),
                ike,
                protection,
                localPeer,
                remotePeer);
        Job job = new Job(system, common.smf119ssSaJobname(), common.smf119ssSaUserID());
        groups.computeIfAbsent(tunnel, key -> new HashMap<>())
                .merge(job, recordTime, LATEST_TIME);
    }

    private static String tunnelIp(InetAddress address)
    {
        return address == null || address.isAnyLocalAddress() ? "" : address.getHostAddress();
    }

    private static Peer peer(
            int authCode,
            int keyType,
            int keyLength,
            int signature)
    {
        String auth = label(authCode, IPSecAuthMethod::from);
        if (IPSecAuthMethod.from(authCode) == IPSecAuthMethod.PRESHARED_KEY || KeyType.from(keyType) == KeyType.NONE)
        {
            return new Peer(auth, "", 0, "");
        }
        return new Peer(auth, certificateLabel(keyType, KeyType::from), keyLength,
                certificateLabel(signature, SignatureMethod::from));
    }

    private static String certificateLabel(int rawValue, IntFunction<? extends Enum<?>> decoder)
    {
        String value = label(rawValue, decoder);
        return value.equals("Unknown") || value.equals("None") ? "" : value;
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

    private static void writeCsv(Map<Tunnel, Map<Job, LocalDateTime>> groups, Function<String, String> hostname)
    {
        writeCsvRow(
                "IKE Version", "Local Tunnel IP", "Local Tunnel Hostname", "Remote Tunnel IP", "Remote Tunnel Hostname",
                "IKE DH Group", "IKE PRF", "IKE Encryption", "IKE Integrity", "IPsec Protocol", "IPsec Mode",
                "IPsec Encryption", "IPsec Integrity", "PFS Group",
                "Local Auth Method", "Local Cert Key", "Local Cert Length", "Local Cert Signature",
                "Remote Auth Method", "Remote Cert Key", "Remote Cert Length", "Remote Cert Signature",
                "System", "Jobname", "Userid", "Last Seen");
        for (var entry : groups.entrySet())
        {
            Tunnel tunnel = entry.getKey();
            IkeSettings ike = tunnel.ike();
            Protection protection = tunnel.protection();
            Peer local = tunnel.localPeer();
            Peer remote = tunnel.remotePeer();
            String localHostname = tunnel.localIp().isEmpty() ? "" : hostname.apply(tunnel.localIp());
            String remoteHostname = tunnel.remoteIp().isEmpty() ? "" : hostname.apply(tunnel.remoteIp());
            var jobs = entry.getValue()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.comparingByKey(JOB_ORDER))
                    .toList();
            for (var seen : jobs)
            {
                Job job = seen.getKey();
                writeCsvRow(
                        ike.version(), tunnel.localIp(), localHostname, tunnel.remoteIp(), remoteHostname,
                        ike.dhGroup(), ike.prf(), ike.encryption(), ike.integrity(), protection.protocol(),
                        protection.mode(), protection.encryption(), protection.integrity(), protection.pfsGroup(),
                        local.authMethod(), local.keyType(), local.keyLength() == 0 ? "" : local.keyLength(),
                        local.signature(), remote.authMethod(), remote.keyType(),
                        remote.keyLength() == 0 ? "" : remote.keyLength(), remote.signature(),
                        job.system(), job.jobname(), job.userid(), SEEN_TIME.format(seen.getValue()));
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

    private static void writeReport(Map<Tunnel, Map<Job, LocalDateTime>> groups, Function<String, String> hostname)
    {
        String headings = String.format(TUNNEL_COLUMNS,
                "IKE Ver", LOCAL_TUNNEL_IP, REMOTE_TUNNEL_IP, "IKE DH", "IKE PRF", "IKE Encryption", "IKE Integrity",
                "IPsec Proto", "Mode", "IPsec Encryption", "IPsec Integrity", "PFS Group")
                + String.format(PEER_COLUMNS, "Auth Method", "Cert Key", "Cert Len", "Cert Sig");
        String localIndent = " ".repeat(headings.indexOf(LOCAL_TUNNEL_IP));
        String remoteIndent = " ".repeat(headings.indexOf(REMOTE_TUNNEL_IP));
        writeSectionHeading("IPsec Key Usage Summary");
        System.out.println(headings);
        for (Tunnel tunnel : groups.keySet())
        {
            writeTunnel(tunnel, hostname, localIndent, remoteIndent);
        }

        System.out.println();
        writeSectionHeading("IPsec Key Usage Detail");
        for (var entry : groups.entrySet())
        {
            System.out.println(headings);
            writeTunnel(entry.getKey(), hostname, localIndent, remoteIndent);
            System.out.println();
            System.out.format(JOB_COLUMNS, "System", "Jobname", "Userid", "Last Seen");
            var jobs = entry.getValue()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.comparingByKey(JOB_ORDER))
                    .toList();
            for (var seen : jobs)
            {
                Job job = seen.getKey();
                System.out.format(JOB_COLUMNS, job.system(), job.jobname(), job.userid(), SEEN_TIME.format(seen.getValue()));
            }
            System.out.println();
        }
    }

    private static void writeSectionHeading(String heading)
    {
        System.out.println(heading);
        System.out.println("-".repeat(heading.length()));
    }

    private static void writeTunnel(
            Tunnel tunnel,
            Function<String, String> hostname,
            String localIndent,
            String remoteIndent)
    {
        IkeSettings ike = tunnel.ike();
        Protection protection = tunnel.protection();
        Peer local = tunnel.localPeer();
        Peer remote = tunnel.remotePeer();
        PeerColumn authMethod = PeerColumn.of(local.authMethod(), remote.authMethod());
        PeerColumn keyType = PeerColumn.of(local.keyType(), remote.keyType());
        PeerColumn keyLength = PeerColumn.of(
                local.keyLength() == 0 ? "" : Integer.toString(local.keyLength()),
                remote.keyLength() == 0 ? "" : Integer.toString(remote.keyLength()));
        PeerColumn signature = PeerColumn.of(local.signature(), remote.signature());
        String tunnelColumns = String.format(TUNNEL_COLUMNS,
                ike.version(), tunnel.localIp(), tunnel.remoteIp(), ike.dhGroup(), ike.prf(), ike.encryption(),
                ike.integrity(), protection.protocol(), protection.mode(), protection.encryption(),
                protection.integrity(), protection.pfsGroup());
        String first = String.format(PEER_COLUMNS, authMethod.first(), keyType.first(), keyLength.first(), signature.first());
        System.out.println((tunnelColumns + first).stripTrailing());
        String second = String.format(PEER_COLUMNS, authMethod.second(), keyType.second(), keyLength.second(), signature.second())
                .stripTrailing();
        if (!second.isEmpty())
        {
            System.out.println(" ".repeat(tunnelColumns.length()) + second);
        }
        String localHostname = tunnel.localIp().isEmpty() ? "" : hostname.apply(tunnel.localIp());
        if (!localHostname.isEmpty())
        {
            System.out.println(localIndent + localHostname);
        }
        String remoteHostname = tunnel.remoteIp().isEmpty() ? "" : hostname.apply(tunnel.remoteIp());
        if (!remoteHostname.isEmpty())
        {
            System.out.println(remoteIndent + remoteHostname);
        }
    }
}
