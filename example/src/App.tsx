import { useCallback, useEffect, useState } from 'react';
import {
  Image,
  Platform,
  Pressable,
  ScrollView,
  StatusBar,
  StyleSheet,
  Switch,
  Text,
  View,
} from 'react-native';
import {
  captureDocument,
  deleteSecure,
  discardCapture,
  isBiometricAvailable,
  isSecureCaptureError,
  listSecure,
  readSecure,
  saveSecure,
  type BiometricStatus,
  type CapturedPage,
  type FrameShape,
  type SecureItem,
} from 'react-native-secure-capture';

// Capture -> quality check -> encrypted save -> (biometric) unlock -> view.
export default function App() {
  const [frame, setFrame] = useState<FrameShape>('document');
  const [page, setPage] = useState<CapturedPage | null>(null);
  const [useBiometrics, setUseBiometrics] = useState(false);
  const [biometrics, setBiometrics] = useState<BiometricStatus | null>(null);
  const [items, setItems] = useState<SecureItem[]>([]);
  const [opened, setOpened] = useState<{ id: string; dataUri: string } | null>(
    null
  );
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const refresh = useCallback(async () => {
    setItems(await listSecure());
  }, []);

  useEffect(() => {
    isBiometricAvailable().then(setBiometrics);
    refresh();
  }, [refresh]);

  const run = async (work: () => Promise<void>) => {
    setBusy(true);
    setMessage(null);
    try {
      await work();
    } catch (e) {
      if (isSecureCaptureError(e, 'E_CANCELLED')) {
        setMessage('Cancelled.');
      } else if (isSecureCaptureError(e)) {
        setMessage(`${e.code}: ${e.message}`);
      } else {
        setMessage(String(e));
      }
    } finally {
      setBusy(false);
    }
  };

  const scan = () =>
    run(async () => {
      if (page) await discardCapture(page.uri);
      setPage(null);
      const result = await captureDocument({ frame });
      setPage(result.pages[0] ?? null);
    });

  const discard = () =>
    run(async () => {
      if (page) await discardCapture(page.uri);
      setPage(null);
    });

  const save = () =>
    run(async () => {
      if (!page) return;
      const item = await saveSecure(page.uri, {
        requireBiometrics: useBiometrics,
      });
      setPage(null);
      setMessage(`Saved and encrypted (${formatSize(item.size)}).`);
      await refresh();
    });

  const open = (item: SecureItem) =>
    run(async () => {
      const result = await readSecure(item.id, {
        prompt: { title: 'Unlock document', subtitle: 'Confirm it is you' },
      });
      setOpened({
        id: item.id,
        dataUri: `data:${result.mimeType};base64,${result.base64}`,
      });
    });

  const remove = (item: SecureItem) =>
    run(async () => {
      await deleteSecure(item.id);
      if (opened?.id === item.id) setOpened(null);
      await refresh();
    });

  const q = page?.quality;

  return (
    <ScrollView
      style={styles.screen}
      contentContainerStyle={styles.content}
      keyboardShouldPersistTaps="handled"
    >
      <Text style={styles.title}>Secure Capture</Text>
      <Text style={styles.muted}>
        Biometrics:{' '}
        {biometrics
          ? biometrics.available
            ? biometrics.biometryType
            : `not available (${biometrics.reason ?? 'unknown'})`
          : '...'}
      </Text>

      <Section title="1. Capture">
        {Platform.OS === 'android' && (
          <View style={styles.row}>
            {(['document', 'id-card'] as const).map((f) => (
              <Chip
                key={f}
                label={f === 'document' ? 'Document' : 'ID card'}
                selected={frame === f}
                onPress={() => setFrame(f)}
              />
            ))}
          </View>
        )}
        <Button
          label={page ? 'Retake' : 'Scan document'}
          onPress={scan}
          disabled={busy}
        />
      </Section>

      {page && q && (
        <Section title="2. Check and save">
          <Image
            source={{ uri: page.uri }}
            style={[
              styles.preview,
              { aspectRatio: page.width / page.height || 1 },
            ]}
            resizeMode="contain"
          />
          <Text style={styles.muted}>
            {page.width} x {page.height}
          </Text>
          <View style={styles.row}>
            <Badge
              ok={!q.isBlurry}
              label={`Sharpness ${Math.round(q.blurScore)}${q.isBlurry ? ' (blurry)' : ''}`}
            />
            <Badge
              ok={!q.isTooDark && !q.isTooBright}
              label={`Brightness ${Math.round(q.brightness)}${
                q.isTooDark ? ' (dark)' : q.isTooBright ? ' (bright)' : ''
              }`}
            />
          </View>
          {!q.ok && (
            <Text style={styles.warn}>
              This photo may be hard to read. Retake it, or save it anyway.
            </Text>
          )}
          <View style={styles.switchRow}>
            <Text style={styles.body}>Require biometrics to open</Text>
            <Switch
              value={useBiometrics}
              onValueChange={setUseBiometrics}
              disabled={!biometrics?.available}
            />
          </View>
          <View style={styles.row}>
            <Button label="Save encrypted" onPress={save} disabled={busy} />
            <Button
              label="Discard"
              onPress={discard}
              disabled={busy}
              secondary
            />
          </View>
        </Section>
      )}

      {message && <Text style={styles.message}>{message}</Text>}

      <Section title={`Saved (${items.length})`}>
        {items.length === 0 && (
          <Text style={styles.muted}>Nothing saved yet.</Text>
        )}
        {items.map((item) => (
          <View key={item.id} style={styles.item}>
            <View style={styles.itemText}>
              <Text style={styles.body}>
                {item.requireBiometrics ? '[biometric] ' : ''}
                {item.id.slice(0, 8)}
              </Text>
              <Text style={styles.muted}>
                {new Date(item.createdAt).toLocaleString()} -{' '}
                {formatSize(item.size)}
              </Text>
            </View>
            <Button
              label="Open"
              onPress={() => open(item)}
              disabled={busy}
              small
            />
            <Button
              label="Delete"
              onPress={() => remove(item)}
              disabled={busy}
              small
              secondary
            />
          </View>
        ))}
      </Section>

      {opened && (
        <Section title="Decrypted (in memory only)">
          <Image
            source={{ uri: opened.dataUri }}
            style={styles.preview}
            resizeMode="contain"
          />
          <Button label="Close" onPress={() => setOpened(null)} secondary />
        </Section>
      )}
    </ScrollView>
  );
}

function formatSize(bytes: number) {
  return bytes > 1024 * 1024
    ? `${(bytes / 1024 / 1024).toFixed(1)} MB`
    : `${Math.round(bytes / 1024)} KB`;
}

function Section(props: { title: string; children: React.ReactNode }) {
  return (
    <View style={styles.section}>
      <Text style={styles.sectionTitle}>{props.title}</Text>
      {props.children}
    </View>
  );
}

function Button(props: {
  label: string;
  onPress: () => void;
  disabled?: boolean;
  secondary?: boolean;
  small?: boolean;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      onPress={props.onPress}
      disabled={props.disabled}
      style={({ pressed }) => [
        styles.button,
        props.secondary && styles.buttonSecondary,
        props.small && styles.buttonSmall,
        (pressed || props.disabled) && styles.buttonDim,
      ]}
    >
      <Text
        style={[
          styles.buttonText,
          props.secondary && styles.buttonTextSecondary,
        ]}
      >
        {props.label}
      </Text>
    </Pressable>
  );
}

function Chip(props: {
  label: string;
  selected: boolean;
  onPress: () => void;
}) {
  return (
    <Pressable
      onPress={props.onPress}
      style={[styles.chip, props.selected && styles.chipSelected]}
    >
      <Text style={[styles.body, props.selected && styles.chipTextSelected]}>
        {props.label}
      </Text>
    </Pressable>
  );
}

function Badge(props: { ok: boolean; label: string }) {
  return (
    <View style={[styles.badge, props.ok ? styles.badgeOk : styles.badgeBad]}>
      <Text style={styles.badgeText}>{props.label}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#f5f5f4' },
  content: {
    padding: 16,
    paddingTop:
      Platform.OS === 'android' ? (StatusBar.currentHeight ?? 24) + 16 : 64,
    paddingBottom: 48,
    gap: 12,
  },
  title: { fontSize: 26, fontWeight: '700', color: '#1c1917' },
  body: { fontSize: 15, color: '#1c1917' },
  muted: { fontSize: 13, color: '#78716c' },
  warn: { fontSize: 14, color: '#b45309' },
  message: { fontSize: 14, color: '#1c1917', fontStyle: 'italic' },
  section: {
    backgroundColor: '#fff',
    borderRadius: 12,
    padding: 14,
    gap: 10,
  },
  sectionTitle: { fontSize: 16, fontWeight: '600', color: '#1c1917' },
  row: { flexDirection: 'row', gap: 8, flexWrap: 'wrap' },
  switchRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  preview: {
    width: '100%',
    minHeight: 160,
    borderRadius: 8,
    backgroundColor: '#e7e5e4',
  },
  button: {
    backgroundColor: '#1c1917',
    paddingHorizontal: 16,
    paddingVertical: 12,
    borderRadius: 8,
    alignItems: 'center',
  },
  buttonSecondary: { backgroundColor: '#e7e5e4' },
  buttonSmall: { paddingVertical: 8, paddingHorizontal: 12 },
  buttonDim: { opacity: 0.5 },
  buttonText: { color: '#fff', fontWeight: '600' },
  buttonTextSecondary: { color: '#1c1917' },
  chip: {
    paddingHorizontal: 12,
    paddingVertical: 6,
    borderRadius: 16,
    borderWidth: 1,
    borderColor: '#d6d3d1',
  },
  chipSelected: { backgroundColor: '#1c1917', borderColor: '#1c1917' },
  chipTextSelected: { color: '#fff' },
  badge: { paddingHorizontal: 10, paddingVertical: 4, borderRadius: 6 },
  badgeOk: { backgroundColor: '#dcfce7' },
  badgeBad: { backgroundColor: '#fee2e2' },
  badgeText: { fontSize: 13, color: '#1c1917' },
  item: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  itemText: { flex: 1 },
});
