#!/usr/bin/env python3
"""Run the complete AapService disconnect callback and Save restart with queued Main and teardown gates."""
from pathlib import Path
import json, os, subprocess, hashlib
HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[3]
SRC=ROOT/'app/src/main/java/com/andrerinas/openheadunit'
OUT=ROOT/'build/host-connection/wireless-cleanup'
OUT.mkdir(parents=True,exist_ok=True)
s=(SRC/'aap/AapService.kt').read_text()
a=s.index('    private fun onDisconnected(state:'); b=s.index('    /** Resume the saved route once',a)
method=s[a:b].replace('this@AapService','this@Service')
# A network that comes up in the wait must not start a sweep that probes the server.
j=s.index('    private fun onWifiJoinDetected(')
join=s[j:s.index('\n    }\n',j)]
assert join.count('commManager.isBusy')==2 and 'isSessionUp()' not in join, 'onWifiJoinDetected ignores a pending server dial'
r=s.index('    private suspend fun restartForAudioSettings(')
e=s.rindex('    /**',r,s.index('     * Schedules a reconnect attempt',r))
restart=s[r:e].replace('private suspend fun','suspend fun').replace('this@AapService','this@Service')
restart=restart.replace('Dispatchers.Main','main').replace('Dispatchers.IO','main')
method+=restart
# The start pick comes before everything in onCreate that reads the settings in effect.
c=s.index('    override fun onCreate()')
create=s[c:s.index('\n    }\n',c)]
reads=['usbLauncherManager.checkAlreadyConnected()','applyBootLoopGuard()','initWifiModeWithOptionalWait()','startCarPlayWireless(']
assert all(create.index('profileSwitcher.startPick()')<create.index(x) for x in reads), 'onCreate picks the profile after a reader of the settings'
# The launcher's real arm recording and terminal ticket lookup, against the fixture's CommManager.
w=(SRC/'connection/wifi/WifiLauncherManager.kt').read_text()
c=w.index('    internal fun cleanupTicketFor('); r=w.index('    internal fun noteRearm()',c)
e=w.index('\n    }\n',r)+len('\n    }\n')
launcher=w[c:e]
# The restart's route choice, as production has it.
p=(SRC/'utils/SettingsProfilePolicy.kt').read_text()
c=p.index('    enum class Route ')
e=p.index('\n    }\n',p.index('    fun restartRoute(',c))+len('\n    }\n')
route='\nobject SettingsProfilePolicy {\n'+p[c:e]+'}\ntypealias Route = SettingsProfilePolicy.Route\n'
(OUT/'Fixture.kt').write_text((HERE/'WirelessCleanupFixture.kt').read_text().replace('// CALLBACK',method).replace('// LAUNCHER_ARM',launcher)+route)
s=(SRC/'connection/wifi/WirelessCleanupGeneration.kt').read_text().replace('package com.andrerinas.openheadunit.connection.wifi','package cleanup')
(OUT/'Generation.kt').write_text(s)
s=(SRC/'connection/SettingsRestartRecovery.kt').read_text().replace('package com.andrerinas.openheadunit.connection','package cleanup')
(OUT/'SettingsRestartRecovery.kt').write_text(s.replace('import com.andrerinas.openheadunit.utils.AppLog\n',''))
(OUT/'method-sha256.txt').write_text(hashlib.sha256(method.encode()).hexdigest()+'\n'+hashlib.sha256(launcher.encode()).hexdigest())
cp=os.pathsep.join(x['path'] for x in json.loads((OUT.parent/'toolchain.json').read_text())['jars'])
subprocess.run(['java','-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-nowarn','-classpath',cp,'-d',str(OUT/'cases.jar'),str(OUT/'Fixture.kt'),str(OUT/'Generation.kt'),str(OUT/'SettingsRestartRecovery.kt')],check=True,timeout=45)
subprocess.run(['java','-cp',str(OUT/'cases.jar')+os.pathsep+cp,'cleanup.FixtureKt'],check=True,timeout=15)
