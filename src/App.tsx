import React, {useState} from 'react';
import {
  Pressable,
  SafeAreaView,
  StatusBar,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import {useReceiverState} from './hooks/useReceiverState';
import {HomeScreen} from './screens/HomeScreen';
import {PlayerScreen} from './screens/PlayerScreen';
import {SettingsScreen} from './screens/SettingsScreen';

type Screen = 'home' | 'player' | 'settings';

export default function App() {
  const [screen, setScreen] = useState<Screen>('home');
  const {
    config,
    status,
    stats,
    isNativeModuleAvailable,
    start,
    stop,
    applyConfig,
  } = useReceiverState();

  return (
    <SafeAreaView style={styles.root}>
      <StatusBar barStyle="light-content" backgroundColor="#0F172A" />

      <View style={styles.content}>
        {screen === 'home' ? (
          <HomeScreen
            config={config}
            status={status}
            isNativeLinked={isNativeModuleAvailable}
            onStart={start}
            onStop={stop}
            onRename={deviceName => applyConfig({deviceName})}
            onOpenPlayer={() => setScreen('player')}
          />
        ) : null}

        {screen === 'player' ? (
          <PlayerScreen
            status={status}
            stats={stats}
            onBack={() => setScreen('home')}
          />
        ) : null}

        {screen === 'settings' ? (
          <SettingsScreen config={config} onUpdate={applyConfig} />
        ) : null}
      </View>

      {screen !== 'player' ? (
        <View style={styles.tabBar}>
          <Pressable
            style={styles.tab}
            onPress={() => setScreen('home')}>
            <Text style={[styles.tabText, screen === 'home' && styles.tabActive]}>
              Home
            </Text>
          </Pressable>
          <Pressable
            style={styles.tab}
            onPress={() => setScreen('settings')}>
            <Text
              style={[
                styles.tabText,
                screen === 'settings' && styles.tabActive,
              ]}>
              Settings
            </Text>
          </Pressable>
        </View>
      ) : null}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
    backgroundColor: '#0F172A',
  },
  content: {
    flex: 1,
  },
  tabBar: {
    flexDirection: 'row',
    borderTopWidth: 1,
    borderTopColor: '#1E293B',
    backgroundColor: '#0B1120',
  },
  tab: {
    flex: 1,
    paddingVertical: 14,
    alignItems: 'center',
  },
  tabText: {
    color: '#94A3B8',
    fontSize: 14,
    fontWeight: '600',
  },
  tabActive: {
    color: '#38BDF8',
  },
});
