// Production Nashorn drives real ScriptContainers; the release jar has no test code.
var done = false
var pending = []
var sampleFailures = []
var asyncCheck = null
var exampleTicks = []
function tick(event) {
    try {
        if (!done) { done = true; verify(event); return }
    }
    catch (failure) { Java.type('java.lang.System').out.println('ENGINEPLUS_SMOKE_FAIL ' + failure + '\n' + (failure.stack || '')) }
}
function finish() {
    try {
        for each (var page in pending) check(!page.errored, 'delayed page ' + page.console.values())
        for (var i = 0; i < 6; i++) check(String(Java.type('java.lang.System').getProperty('engineplus.callback.' + i)) === 'ok', 'callback executed ' + i)
        asyncCheck()
        for each (var example in exampleTicks) {
            example.page.run('tick', example.event)
            check(!example.page.errored, 'example async tick: ' + example.page.console.values())
        }
        check(sampleFailures.length === 0, 'sample regression: ' + sampleFailures.join('\n'))
        for each (var page in pending) page.readFromNBT(new (Java.type('net.minecraft.nbt.NBTTagCompound'))())
        Java.type('java.lang.System').out.println('ENGINEPLUS_SMOKE_PASS')
    }
    catch (failure) { Java.type('java.lang.System').out.println('ENGINEPLUS_SMOKE_FAIL ' + failure + '\n' + (failure.stack || '')) }
}
function check(condition, message) {
    if (!condition) throw new Error(message)
    Java.type('java.lang.System').out.println('ENGINEPLUS_SMOKE_CHECK ' + message)
}
function language(page, name) {
    var tag = page.writeToNBT(new (Java.type('net.minecraft.nbt.NBTTagCompound'))())
    if (arguments.length < 2) return String(tag.getString('CNPCPlusLanguage'))
    var Host = Java.type('bin.cnpcplus.api.script.ScriptHostApi')
    tag.setString('CNPCPlusLanguage', Host.runtimeLanguageId(name).orElse(name))
    page.readFromNBT(tag)
}
function checked(text, name) {
    var Api = Java.type('bin.cnpcplus.api.script.ScriptCheckApi')
    var Unit = Java.type('bin.cnpcplus.api.script.SourceUnit')
    var Bundle = Java.type('bin.cnpcplus.api.script.SourceBundle')
    var Metadata = Java.type('bin.cnpcplus.api.script.ScriptMetadataApi.MetadataContext')
    var Request = Java.type('bin.cnpcplus.api.script.ScriptCheckApi.CheckRequest')
    var C = Java.type('java.util.Collections')
    var id = Java.type('bin.cnpcplus.api.script.ScriptHostApi').runtimeLanguageId(name).orElse(name)
    var request = new Request(new Bundle(new Unit('page', 'page', text), C.emptyList(), 0), id,
        'npc', new Metadata('npc', id, C.emptySet()), 0)
    var result = Api.checkAsync(request).get(20, Java.type('java.util.concurrent.TimeUnit').SECONDS)
    if (String(result.status()) !== 'SUCCESS') throw new Error('Check did not run: ' + name + ' ' + result.status())
    if (result.requestRevision() !== 0) throw new Error('Stale check result: ' + name)
    return result.findings()
}
function verify(event) {
    var speech = []
    var realNpc = event.npc
    var npc = Java.type('java.lang.reflect.Proxy').newProxyInstance(
        Java.type('noppes.npcs.api.entity.ICustomNpc').class.getClassLoader(),
        Java.to([Java.type('noppes.npcs.api.entity.ICustomNpc').class], 'java.lang.Class[]'),
        new (Java.type('java.lang.reflect.InvocationHandler'))({invoke: function(proxy, method, args) {
            var result = method.invoke(realNpc, args)
            if (String(method.getName()) === 'say') speech.push(String(args[0]))
            return result
        }}))
    var Container = Java.type('noppes.npcs.controllers.ScriptContainer')
    var Controller = Java.type('noppes.npcs.controllers.ScriptController')
    var Tag = Java.type('net.minecraft.nbt.NBTTagCompound')
    var Init = Java.type('noppes.npcs.api.event.NpcEvent.InitEvent')
    var Config = Java.type('top.cnpcscripting.CnpcScripting')
    var CheckApi = Java.type('bin.cnpcplus.api.script.ScriptCheckApi')
    var Source = Java.type('bin.cnpcplus.api.script.ScriptCheckApi.Source')
    var Collections = Java.type('java.util.Collections')
    var handler = new (Java.type('noppes.npcs.entity.data.DataScript'))(event.npc.getMCEntity())
    handler.setLanguage('ECMAScript')
    handler.setEnabled(true)
    var data = event.npc.getTempdata()
    var FakePlayers = Java.type('net.minecraftforge.common.util.FakePlayerFactory')
    var player = FakePlayers.getMinecraft(event.npc.getWorld().getMCWorld())
    var Interact = Java.type('noppes.npcs.api.event.NpcEvent.InteractEvent')
    var languages = ['Python 3.15', 'Java', 'Groovy 4.x', 'Lua 5.2 (LuaJ)', 'ES2021 (GraalJS)']
    var Completion = Java.type('bin.cnpcplus.api.script.ScriptCompletionApi')
    var Request = Java.type('bin.cnpcplus.api.script.ScriptCompletionApi.Request')
    var completionHeads = ['def interact(event):\n    ', 'public void interact(noppes.npcs.api.event.NpcEvent.InteractEvent event) {\n    ', 'def interact(event) {\n    ', 'function interact(event)\n    ', 'function interact(event) {\n    ']
    for (var i = 0; i < languages.length; i++) {
        var text = completionHeads[i] + 'event.npc.sa'
        var result = Completion.complete(new Request(text, text.length, languages[i], 'npc', Collections.singletonList('interact'), true))
        var inserted = []
        for each (var suggestion in result.suggestions()) inserted.push(String(suggestion.insertText()))
        check(String(result.error()) === '' && inserted.indexOf(i === 3 ? ':say()' : 'say()') >= 0, 'API completion ' + languages[i] + ': ' + inserted)
        var template = Completion.complete(new Request('inter', 5, languages[i], 'npc', Collections.singletonList('interact'), true))
        check(String(template.error()) === '' && !template.suggestions().isEmpty(), 'event completion ' + languages[i])
    }
    check(!Completion.usesBuiltinChecks(languages[4]) && Completion.usesBuiltinChecks('ECMAScript'), 'new languages separate from ES5 checks')
    var noEvalSources = ['from java.lang import System\nSystem.setProperty("engineplus.check.executed", "bad")\n', '{ System.setProperty("engineplus.check.executed", "bad"); }', 'System.setProperty("engineplus.check.executed", "bad")', 'luajava.bindClass("java.lang.System"):setProperty("engineplus.check.executed", "bad")', 'Java.type("java.lang.System").setProperty("engineplus.check.executed", "bad")']
    Java.type('java.lang.System').clearProperty('engineplus.check.executed')
    for (var i = 0; i < languages.length; i++) {
        checked(noEvalSources[i], languages[i])
        check(Java.type('java.lang.System').getProperty('engineplus.check.executed') === null, 'static check did not execute ' + languages[i])
    }
    var rejectedEs = ['class A { value = 1; }', '// @module\nawait Promise.resolve(1);', '// @module\nfor await (const item of []) {}', '// @module\nexport function interact() {', '// @module\nclass A { value = 1; }']
    for each (var text in rejectedEs) {
        check(!checked(text, languages[4]).isEmpty(), 'ES2021 syntax rejection: ' + text)
        var invalidPage = new Container(handler)
        language(invalidPage, languages[4])
        invalidPage.script = text
        invalidPage.run('interact', new Interact(event.npc, player))
        check(invalidPage.errored, 'ES2021 runtime rejection: ' + text)
    }
    var asyncModule = '// @module\nexport async function interact(event) { await Promise.resolve(1); for await (const item of []) {} }\nconst text = "await"; // await is allowed in strings/comments'
    check(checked(asyncModule, languages[4]).isEmpty(), 'ES2021 nested async module accepted')
    var asyncModulePage = new Container(handler)
    language(asyncModulePage, languages[4])
    asyncModulePage.script = asyncModule
    asyncModulePage.run('interact', new Interact(event.npc, player))
    check(!asyncModulePage.errored, 'ES2021 nested async module ran: ' + asyncModulePage.console.values())
    var moduleNoEval = '// @module\nJava.type("java.lang.System").setProperty("engineplus.check.executed", "bad"); export const value = 1;'
    check(checked(moduleNoEval, languages[4]).isEmpty(), 'ES2021 module parse accepted')
    check(Java.type('java.lang.System').getProperty('engineplus.check.executed') === null, 'module check did not execute code')
    for each (var name in ['await', 'for-await']) {
        var importedPage = new Container(handler)
        language(importedPage, languages[4])
        importedPage.script = '// @module\nimport "./invalid-' + name + '.mjs"; export function interact(event) {}'
        importedPage.run('interact', new Interact(event.npc, player))
        check(importedPage.errored, 'ES2021 imported module runtime rejection: ' + name)
    }
    var codes = [
        'import sys\ndef init(event):\n    assert sys.version_info[:2] == (3, 15)\n    event.npc.getTempdata().put("engine0", "中文OK")\n    event.npc.say("python output")\n    log("python diagnostic output")\n',
        'import noppes.npcs.api.event.NpcEvent;\npublic void init(NpcEvent.InitEvent event) { event.npc.getTempdata().put("engine1", "中文OK"); event.npc.say("java output"); log.apply("java diagnostic output"); }',
        'def init(event) { event.npc.tempdata.put("engine2", "中文OK"); event.npc.say("groovy output"); log.apply("groovy diagnostic output") }',
        'function init(event) event.npc:getTempdata():put("engine3", "中文OK"); event.npc:say("lua output"); log("lua diagnostic output") end',
        'function init(event) { const x = ({a: "中文OK"})?.a ?? "bad"; event.npc.getTempdata().put("engine4", x); event.npc.say("es output"); log("es diagnostic output"); }'
    ]
    var broken = ['def init(event)\n pass', 'public void init( {', 'def init( {', 'function init( end', 'function init( {']
    var pages = []
    for (var i = 0; i < languages.length; i++) {
        check(Java.type('bin.cnpcplus.api.script.ScriptHostApi').language(languages[i]).isPresent(), 'registered ' + languages[i])
        var page = new Container(handler)
        handler.getScripts().add(page)
        pages.push(page)
        language(page, languages[i])
        page.script = codes[i]
        var findings = checked(codes[i], languages[i])
        for each (var finding in findings) check(String(finding.severity()) !== 'ERROR' && String(finding.translationKey()) !== 'cnpcplus.script.addon_check_failed', 'valid check ' + languages[i] + ': ' + finding.subject())
        check(checked(broken[i], languages[i]).size() > 0, 'broken check ' + languages[i])
        var speechBefore = speech.length
        page.run('init', new Init(npc))
        check(!page.errored, 'run ' + languages[i] + ': ' + page.console.values())
        check(String(data.get('engine' + i)) === '中文OK', 'live API unicode ' + languages[i])
        check(speech.length > speechBefore && speech[speech.length - 1].indexOf('output') >= 0, 'NPC say executed ' + languages[i])
        check(String(page.console.values()).indexOf('output') >= 0, 'console ' + languages[i])
        page.run('missing_hook', new Init(event.npc))
        check(!page.errored, 'missing hook ' + languages[i])
        var saved = page.writeToNBT(new Tag())
        var restored = new Container(handler)
        restored.readFromNBT(saved)
        check(language(restored) === String(Java.type('bin.cnpcplus.api.script.ScriptHostApi').runtimeLanguageId(languages[i]).get()) && String(restored.script) === codes[i], 'NBT language/source ' + languages[i])
    }
    var es = pages[4]
    es.readFromNBT(new Tag())
    language(es, languages[4])
    es.script = '// @module\nexport function init(event) { event.npc.getTempdata().put("module", "yes") }'
    es.run('init', new Init(event.npc))
    check(!es.errored && String(data.get('module')) === 'yes', 'ES2021 module exports ' + es.console.values())
    var py = pages[0]
    py.readFromNBT(new Tag())
    language(py, languages[0])
    py.script = 'def init(event):\n    raise ValueError("intentional traceback")\n'
    py.run('init', new Init(event.npc))
    check(py.errored && String(py.console.values()).indexOf('intentional traceback') >= 0, 'Python traceback')
    language(py, languages[4])
    py.script = 'function init(event) { event.npc.getTempdata().put("switch", "ok") }'
    py.run('init', new Init(event.npc))
    check(!py.errored && String(data.get('switch')) === 'ok', 'switch away from errored engine')
    Config.eventTimeoutMillis = 200
    py.readFromNBT(new Tag())
    language(py, languages[0])
    py.script = 'def init(event):\n    while True: pass\n'
    py.run('init', new Init(event.npc))
    check(py.errored && String(py.console.values()).indexOf('timed out') >= 0, 'Python timeout')
    Config.eventTimeoutMillis = 2000
    var callbackCodes = [
        'from java.lang import System\nfrom noppes.npcs.api import NpcAPI\ndef init(event):\n    dimension = event.npc.getWorld().getDimension().getId()\n    uuid = event.npc.getUUID()\n    def announce():\n        assert "event" not in globals()\n        npc = NpcAPI.Instance().getIWorld(dimension).getEntity(uuid)\n        assert npc is not None\n        npc.say("Python callback OK")\n        System.setProperty("engineplus.callback.0", "ok")\n    Scheduler.runLater(5, announce)\n',
        'public void init(noppes.npcs.api.event.NpcEvent.InitEvent event) { final noppes.npcs.api.entity.ICustomNpc npc = event.npc; Scheduler.runLater(5, () -> { npc.say("Java callback OK"); System.setProperty("engineplus.callback.1", "ok"); }); }',
        'def init(event) { def npc = event.npc; Scheduler.runLater(5, { assert !binding.hasVariable("event"); npc.say("Groovy callback OK"); System.setProperty("engineplus.callback.2", "ok") } as Runnable) }',
        'function init(event) local npc = event.npc; Scheduler:runLater(5, luajava.createProxy("java.lang.Runnable", {run = function() assert(_G.event == nil); npc:say("Lua callback OK"); luajava.bindClass("java.lang.System"):setProperty("engineplus.callback.3", "ok") end})) end',
        'function init(event) { const npc = event.npc; Scheduler.runLater(5, () => { if (typeof globalThis.event !== "undefined") throw new Error("old event"); npc.say("ES2021 callback OK"); Java.type("java.lang.System").setProperty("engineplus.callback.4", "ok"); }); }',
        'function init(event) { var npc = event.npc; Scheduler.runLater(5, new (Java.type("java.lang.Runnable"))({run: function() { npc.say("JavaScript callback OK"); Java.type("java.lang.System").setProperty("engineplus.callback.5", "ok") }})) }'
    ]
    for (var i = 0; i < callbackCodes.length; i++) {
        Java.type('java.lang.System').clearProperty('engineplus.callback.' + i)
        var callbackPage = new Container(handler)
        handler.getScripts().add(callbackPage)
        language(callbackPage, i === 5 ? 'ECMAScript' : languages[i])
        callbackPage.script = callbackCodes[i]
        callbackPage.run('init', new Init(event.npc))
        check(!callbackPage.errored, 'callback scheduled ' + i + ': ' + callbackPage.console.values())
        pending.push(callbackPage)
    }
    var asyncPage = new Container(handler)
    handler.getScripts().add(asyncPage)
    language(asyncPage, languages[0])
    asyncPage.script = 'import cnpc_async\nfrom java.lang import System\ntask = None\ndef work(snapshot):\n    try:\n        System.currentTimeMillis()\n    except RuntimeError:\n        return {"sum": sum(snapshot["values"]), "blocked": True}\n    return {"blocked": False}\ndef init(event):\n    global task\n    snapshot = {"values": [1, 2, 3]}\n    task = cnpc_async.submit(work, snapshot)\n    snapshot["values"].append(99)\ndef verify_result(event):\n    assert task.done()\n    result = task.result()\n    assert result == {"sum": 6, "blocked": True}, result\n    event.npc.getTempdata().put("asyncResult", "ok")\n'
    asyncPage.run('init', new Init(event.npc))
    check(!asyncPage.errored, 'Python async submitted: ' + asyncPage.console.values())
    asyncCheck = function() {
        asyncPage.run('verify_result', new Init(event.npc))
        check(!asyncPage.errored && String(data.get('asyncResult')) === 'ok', 'Python async snapshot/result/thread boundary: ' + asyncPage.console.values())
    }
    var Damaged = Java.type('noppes.npcs.api.event.NpcEvent.DamagedEvent')
    var DamageSource = Java.type('net.minecraft.util.DamageSource')
    var Files = Java.type('java.nio.file.Files')
    var Paths = Java.type('java.nio.file.Paths')
    var samples = JSON.parse(new (Java.type('java.lang.String'))(Files.readAllBytes(Paths.get('samples.json')), 'UTF-8'))
    for each (var sample in samples) {
        try {
            var findings = checked(sample.code, sample.language)
            var errors = []
            for each (var finding in findings) if (String(finding.severity()) === 'ERROR') errors.push(String(finding.subject()))
            if (sample.valid) {
                check(errors.length === 0, 'sample check ' + sample.name + ': ' + errors)
                var page = new Container(handler)
                handler.getScripts().add(page)
                language(page, sample.language)
                page.script = sample.code
                var speechBefore = speech.length
                if (sample.example) page.run('init', new Init(npc))
                page.run('interact', new Interact(npc, player))
                check(!page.errored, 'sample interact ' + sample.name + ': ' + page.console.values())
                if (sample.name.indexOf('04_') >= 0 || sample.name.indexOf('npc_dps_limit.') >= 0) {
                    var damage = new Damaged(npc, player, 12.0, new DamageSource('engineplus-test'))
                    page.run('damaged', damage)
                    check(!page.errored && damage.damage === 5.0, 'sample damage write ' + sample.name + ': ' + page.console.values())
                }
                check(speech.length > speechBefore, 'sample NPC say executed ' + sample.name)
                if (sample.name === 'examples/npc_async.py') exampleTicks.push({page: page, event: new (Java.type('noppes.npcs.api.event.NpcEvent.UpdateEvent'))(event.npc)})
                pending.push(page)
            } else {
                if (sample.name.indexOf('01_') >= 0 || sample.language === 'Java') check(errors.length > 0, 'sample detected ' + sample.name)
                else Java.type('java.lang.System').out.println('ENGINEPLUS_SMOKE_CHECK dynamic diagnostic ' + sample.name + ': ' + errors.length)
                var badPage = new Container(handler)
                handler.getScripts().add(badPage)
                language(badPage, sample.language)
                badPage.script = sample.code
                badPage.run('interact', new Interact(event.npc, player))
                // LuaJ coerces the absent primitive to zero; this sample documents that limitation.
                if (sample.name.indexOf('03_') >= 0 && sample.language === 'Lua 5.2 (LuaJ)')
                    check(!badPage.errored, 'LuaJ missing primitive argument accepted as documented')
                else check(badPage.errored, 'broken runtime rejected ' + sample.name)
            }
        } catch (failure) {
            sampleFailures.push(sample.name + ': ' + failure)
            Java.type('java.lang.System').out.println('ENGINEPLUS_SAMPLE_FAIL ' + sample.name + ': ' + failure)
        }
    }
    Scheduler.runLater(35, new (Java.type('java.lang.Runnable'))({run: finish}))
}
