package io.lvjb.demo.schneider;

import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
import io.lvjb.demo.schneider.ConfigState.ModalKind;
import io.lvjb.demo.schneider.ConfigState.Section;
import io.lvjb.demo.schneider.ConfigState.SubPage;

import java.util.function.Function;

/**
 * Typed MVI Intent hierarchy for {@code SchneiderConfigApp}.
 * Every user interaction in Views dispatches an immutable {@code ConfigIntent}
 * to {@link ConfigStore#dispatch(ConfigIntent)} — zero direct state mutation in Views.
 */
public interface ConfigIntent {

    // --- Shell / Navigation / Global ---
    final class ToggleDarkMode implements ConfigIntent {}
    final class SelectSection implements ConfigIntent {
        public final Section section;
        public SelectSection(Section section) { this.section = section; }
    }
    final class OpenSubPage implements ConfigIntent {
        public final SubPage page;
        public OpenSubPage(SubPage page) { this.page = page; }
    }
    final class GoBack implements ConfigIntent {}
    final class Save implements ConfigIntent {}
    final class OpenModal implements ConfigIntent {
        public final ModalKind kind;
        public final String message;
        public OpenModal(ModalKind kind, String message) { this.kind = kind; this.message = message; }
        public OpenModal(ModalKind kind) { this(kind, ""); }
    }
    final class DismissModal implements ConfigIntent {}
    final class ConfirmRunMode implements ConfigIntent {}

    // --- 1.1 Network ---
    final class SelectNetTab implements ConfigIntent {
        public final int index;
        public SelectNetTab(int index) { this.index = index; }
    }
    final class ToggleNetEnabled implements ConfigIntent {}
    final class ToggleNetDhcp implements ConfigIntent {}
    final class ToggleNetDns implements ConfigIntent {}
    final class SetNetField implements ConfigIntent {
        public enum Field { IP, SUBNET, GATEWAY, HOST_NAME, DNS_SERVER }
        public final Field field;
        public final String value;
        public SetNetField(Field field, String value) { this.field = field; this.value = value; }
    }

    // --- 1.2 Setting ---
    final class ToggleBuzzer implements ConfigIntent {}
    final class SetBacklightWait implements ConfigIntent {
        public final String wait;
        public SetBacklightWait(String wait) { this.wait = wait; }
    }
    final class ToggleCom1Power implements ConfigIntent {}
    final class ToggleOperationSwitch implements ConfigIntent {}
    final class ToggleEthDownload implements ConfigIntent {}

    // --- 1.3 Self Test ---
    final class SelectSelfTestTarget implements ConfigIntent {
        public final String target;
        public SelectSelfTestTarget(String target) { this.target = target; }
    }
    final class SelectCom2Mode implements ConfigIntent {
        public final String mode;
        public SelectCom2Mode(String mode) { this.mode = mode; }
    }
    final class RunSelfTest implements ConfigIntent {
        public final boolean simulateFail;
        public RunSelfTest(boolean simulateFail) { this.simulateFail = simulateFail; }
    }

    // --- 1.4 IO Manager ---
    final class SelectIoTab implements ConfigIntent {
        public final int tab;
        public SelectIoTab(int tab) { this.tab = tab; }
    }
    final class SelectIoDriver implements ConfigIntent {
        public final String driver;
        public SelectIoDriver(String driver) { this.driver = driver; }
    }
    final class SelectIoEquipment implements ConfigIntent {
        public final String equipment;
        public SelectIoEquipment(String equipment) { this.equipment = equipment; }
    }
    final class SetEqSecondaryEnabled implements ConfigIntent {
        public final boolean enabled;
        public SetEqSecondaryEnabled(boolean enabled) { this.enabled = enabled; }
    }
    final class SetEqField implements ConfigIntent {
        public enum Field { IP, SECONDARY_IP, UNIT_NUMBER, FRAME_LENGTH, DOUBLE_WORD_ORDER, ASCII_BYTE_ORDER }
        public final Field field;
        public final String value;
        public SetEqField(Field field, String value) { this.field = field; this.value = value; }
    }

    // --- 1.5 Web Gate ---
    final class SelectWebGatePolicy implements ConfigIntent {
        public final int policy;
        public SelectWebGatePolicy(int policy) { this.policy = policy; }
    }
    final class SelectWebGateIpIdx implements ConfigIntent {
        public final int index;
        public SelectWebGateIpIdx(int index) { this.index = index; }
    }
    final class AddWebGateIp implements ConfigIntent {
        public final String ip;
        public AddWebGateIp(String ip) { this.ip = ip; }
    }
    final class DeleteSelectedWebGateIp implements ConfigIntent {}

    // --- 1.6 Secure Connect ---
    final class ToggleSecureConnect implements ConfigIntent {}
    final class SetSmeField implements ConfigIntent {
        public enum Field { SERVER, TOKEN, PROXY_ADDR, PROXY_USER, PROXY_PASS }
        public final Field field;
        public final String value;
        public SetSmeField(Field field, String value) { this.field = field; this.value = value; }
    }

    // --- 1.7 Wireless ---
    final class SelectWirelessTab implements ConfigIntent {
        public final int tab;
        public SelectWirelessTab(int tab) { this.tab = tab; }
    }
    final class ToggleWifi implements ConfigIntent {}
    final class SetWifiMode implements ConfigIntent {
        public final String mode;
        public SetWifiMode(String mode) { this.mode = mode; }
    }
    final class ConnectWifi implements ConfigIntent {
        public final String ssid;
        public ConnectWifi(String ssid) { this.ssid = ssid; }
    }
    final class ScanWifi implements ConfigIntent {}
    final class SetHotspotField implements ConfigIntent {
        public enum Field { SSID, ENCRYPTION, PASSWORD, BAND }
        public final Field field;
        public final String value;
        public SetHotspotField(Field field, String value) { this.field = field; this.value = value; }
    }
    final class ToggleHotspotShowPass implements ConfigIntent {}
    final class ToggleWifiPassthrough implements ConfigIntent {}
    final class SetHiddenWifiField implements ConfigIntent {
        public final boolean isPassword;
        public final String value;
        public SetHiddenWifiField(boolean isPassword, String value) {
            this.isPassword = isPassword;
            this.value = value;
        }
    }
    final class JoinHiddenWifi implements ConfigIntent {}
    final class ToggleCellular implements ConfigIntent {}
    final class SetCellularField implements ConfigIntent {
        public final boolean isSubnet;
        public final String value;
        public SetCellularField(boolean isSubnet, String value) {
            this.isSubnet = isSubnet;
            this.value = value;
        }
    }
    final class SetCellularAutoTrigger implements ConfigIntent {
        public final boolean auto;
        public SetCellularAutoTrigger(boolean auto) { this.auto = auto; }
    }

    // --- 1.8 VPN ---
    final class ToggleVpn implements ConfigIntent {}
    final class SetVpnDomain implements ConfigIntent {
        public final String domain;
        public SetVpnDomain(String domain) { this.domain = domain; }
    }

    // --- 2.x System ---
    final class SetDatePart implements ConfigIntent {
        public enum Part { YEAR, MONTH, DAY, HOUR, MIN, SEC }
        public final Part part;
        public final String value;
        public SetDatePart(Part part, String value) { this.part = part; this.value = value; }
    }
    final class SetTimeZone implements ConfigIntent {
        public final String timeZone;
        public SetTimeZone(String timeZone) { this.timeZone = timeZone; }
    }
    final class ToggleDstAuto implements ConfigIntent {}
    final class SetDstType implements ConfigIntent {
        public final String type;
        public SetDstType(String type) { this.type = type; }
    }
    final class SetDstAmount implements ConfigIntent {
        public final String amount;
        public SetDstAmount(String amount) { this.amount = amount; }
    }
    final class SetDstSpec implements ConfigIntent {
        public final boolean isSubtract;
        public final String spec;
        public SetDstSpec(boolean isSubtract, String spec) {
            this.isSubtract = isSubtract;
            this.spec = spec;
        }
    }
    final class SelectLanguage implements ConfigIntent {
        public final String language;
        public SelectLanguage(String language) { this.language = language; }
    }
    final class SetBrightness implements ConfigIntent {
        public final int value;
        public SetBrightness(int value) { this.value = value; }
    }

    // --- 3.x Diagnostics ---
    final class SelectDiagVarEquip implements ConfigIntent {
        public final String equipment;
        public SelectDiagVarEquip(String equipment) { this.equipment = equipment; }
    }
    final class ToggleDiagVarTest implements ConfigIntent {}
    final class DeleteDiagVarLogs implements ConfigIntent {}
    final class SelectDiagStatEquip implements ConfigIntent {
        public final String equipment;
        public SelectDiagStatEquip(String equipment) { this.equipment = equipment; }
    }
    final class ToggleDiagScanning implements ConfigIntent {}
    final class RolloverStats implements ConfigIntent {}

    // --- On-Screen Keyboard ---
    final class OpenKeyboard implements ConfigIntent {
        public final String label;
        public final String initialValue;
        public final KeyboardMode mode;
        public final Function<String, ConfigIntent> commitIntentFactory;
        public OpenKeyboard(String label, String initialValue, KeyboardMode mode,
                            Function<String, ConfigIntent> commitIntentFactory) {
            this.label = label;
            this.initialValue = initialValue;
            this.mode = mode;
            this.commitIntentFactory = commitIntentFactory;
        }
    }
    final class KbAppend implements ConfigIntent {
        public final String ch;
        public KbAppend(String ch) { this.ch = ch; }
    }
    final class KbBackspace implements ConfigIntent {}
    final class KbClear implements ConfigIntent {}
    final class KbToggleShift implements ConfigIntent {}
    final class KbToggleSymbols implements ConfigIntent {}
    final class KbToggleMode implements ConfigIntent {}
    final class KbCommit implements ConfigIntent {}
    final class KbClose implements ConfigIntent {}
}
