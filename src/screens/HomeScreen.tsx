import React, {useState} from 'react';
import {
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import {StatusCard} from '../components/StatusCard';
import type {ReceiverConfig, ReceiverStatus} from '../types/receiver';

interface HomeScreenProps {
  config: ReceiverConfig;
  status: ReceiverStatus;
  isNativeLinked: boolean;
  onStart: () => Promise<void>;
  onStop: () => Promise<void>;
  onRename: (deviceName: string) => Promise<void>;
  onOpenPlayer: () => void;
}

export function HomeScreen({
  config,
  status,
  isNativeLinked,
  onStart,
  onStop,
  onRename,
  onOpenPlayer,
}: HomeScreenProps) {
  const [nameDraft, setNameDraft] = useState(config.deviceName);
  const isRunning = status.state !== 'idle' && status.state !== 'error';

  return (
    <View style={styles.container}>
      <Text style={styles.heading}>MyAirReceiver</Text>

      <StatusCard status={status} isNativeLinked={isNativeLinked} />

      <View style={styles.field}>
        <Text style={styles.label}>Receiver Name</Text>
        <TextInput
          value={nameDraft}
          onChangeText={setNameDraft}
          onBlur={() => onRename(nameDraft.trim() || 'MyAirReceiver')}
          placeholder="MyAirReceiver"
          placeholderTextColor="#64748B"
          style={styles.input}
        />
      </View>

      <Pressable
        style={[styles.button, isRunning ? styles.stopButton : styles.startButton]}
        onPress={isRunning ? onStop : onStart}>
        <Text style={styles.buttonText}>
          {isRunning ? 'Stop Receiver' : 'Start Receiver'}
        </Text>
      </Pressable>

      <Pressable style={styles.secondaryButton} onPress={onOpenPlayer}>
        <Text style={styles.secondaryText}>Open Player View</Text>
      </Pressable>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    padding: 20,
    gap: 16,
  },
  heading: {
    color: '#F8FAFC',
    fontSize: 28,
    fontWeight: '700',
  },
  field: {
    gap: 6,
  },
  label: {
    color: '#CBD5E1',
    fontSize: 14,
  },
  input: {
    backgroundColor: '#1E2430',
    color: '#F8FAFC',
    borderRadius: 10,
    paddingHorizontal: 14,
    paddingVertical: 12,
    fontSize: 16,
  },
  button: {
    borderRadius: 10,
    paddingVertical: 14,
    alignItems: 'center',
  },
  startButton: {
    backgroundColor: '#0EA5E9',
  },
  stopButton: {
    backgroundColor: '#EF4444',
  },
  buttonText: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '600',
  },
  secondaryButton: {
    borderWidth: 1,
    borderColor: '#334155',
    borderRadius: 10,
    paddingVertical: 12,
    alignItems: 'center',
  },
  secondaryText: {
    color: '#E2E8F0',
    fontSize: 15,
  },
});
