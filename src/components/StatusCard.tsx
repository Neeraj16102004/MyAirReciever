import React from 'react';
import {StyleSheet, Text, View} from 'react-native';
import type {ReceiverStatus} from '../types/receiver';

interface StatusCardProps {
  status: ReceiverStatus;
  isNativeLinked: boolean;
}

const STATE_LABELS: Record<ReceiverStatus['state'], string> = {
  idle: 'Stopped',
  starting: 'Starting…',
  advertising: 'Ready — Waiting for sender',
  connected: 'Client Connected',
  streaming: 'Streaming',
  error: 'Error',
};

export function StatusCard({status, isNativeLinked}: StatusCardProps) {
  return (
    <View style={styles.card}>
      <Text style={styles.label}>Status</Text>
      <Text style={styles.value}>{STATE_LABELS[status.state]}</Text>
      <Text style={styles.meta}>Device: {status.deviceName}</Text>
      {status.clientName ? (
        <Text style={styles.meta}>
          Client: {status.clientName}
          {status.clientIp ? ` (${status.clientIp})` : ''}
        </Text>
      ) : null}
      {status.error ? <Text style={styles.error}>{status.error}</Text> : null}
      <Text style={styles.badge}>
        {isNativeLinked ? 'Native module linked' : 'Mock mode (unlinked)'}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: '#1E2430',
    borderRadius: 12,
    padding: 16,
    gap: 6,
  },
  label: {
    color: '#94A3B8',
    fontSize: 12,
    textTransform: 'uppercase',
    letterSpacing: 0.8,
  },
  value: {
    color: '#F8FAFC',
    fontSize: 20,
    fontWeight: '600',
  },
  meta: {
    color: '#CBD5E1',
    fontSize: 14,
  },
  error: {
    color: '#F87171',
    fontSize: 13,
  },
  badge: {
    marginTop: 4,
    color: '#38BDF8',
    fontSize: 12,
  },
});
