const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const script = fs.readFileSync(__dirname + '/../res/raw/retry.js', 'utf8');
const site = 'https://faptap.net';
const handy = 'https://www.handyfeeling.com';
const setup = handy + '/api/handy-rest/v3/hssp/setup';
const source = site + '/api/assets/scripts/123.csv';
const upload = handy + '/api/hosting/v2/upload';
const hosted = handy + '/api/hosting/v2/download/test';
const body = JSON.stringify({url:source + '?token=sample'});
const init = {method:'PUT', body, headers:{Authorization:'sample'}};

function player({status=400, csv='0,0\n500,99\n', target=hosted, hide=false, cancel=false}={}) {
    const calls = [];
    const document = {hidden:false};
    const window = {addEventListener(){}, async fetch(url, options) {
        calls.push({url, options});
        if (calls.length === 1) return new Response(null, {status});
        if (url === source) {
            document.hidden = hide;
            return new Response(csv);
        }
        if (url === upload) {
            if (cancel) window.__shuffleCancelRetry();
            return Response.json({url:target});
        }
        return Response.json({play_state:2});
    }};
    vm.runInNewContext(script, {window, top:window, location:new URL(site+'/v/42'), document,
        URL, FormData, Blob, setTimeout, clearTimeout, AbortController});
    return {calls, cancel:window.__shuffleCancelRetry, run:(url=setup, options=init)=>window.fetch(url,options)};
}

test('a late 400 after player timeout never initiates a transfer',async () => {
    const p = player();
    const pending = p.run();
    p.cancel();
    assert.equal((await pending).status,400);
    assert.equal(p.calls.length,1);
});

test('one setup retry, no secret or title in the upload',async () => {
    const p = player();
    assert.equal((await p.run()).status,200);
    assert.deepEqual(p.calls.map(c=>c.url), [setup, source, upload, setup]);
    const options = p.calls[2].options;
    assert.equal(options.credentials,'omit');
    assert.equal(options.referrerPolicy,'no-referrer');
    assert.equal(options.headers,undefined);
    assert.equal(options.redirect,'error');
    assert.deepEqual([...options.body.keys()], ['file']);
    const file = options.body.get('file');
    assert.equal(file.name,'sync.csv');
    assert.equal(await file.text(),'0,0\n500,99\n');
    assert.deepEqual(JSON.parse(p.calls[3].options.body),{url:hosted});
    assert.equal(p.calls[3].options.headers,init.headers);
});

test('only a rejected v3 setup with a local script qualifies',async () => {
    for (const status of [200,401,403,429,500]) {
        const p = player({status});
        assert.equal((await p.run()).status,status);
        assert.equal(p.calls.length,1);
    }
    for (const [url, options] of [[setup.replace('setup','play'),init],
        [setup,{...init,method:'GET'}],[setup,{...init,body:'{}'}],
        [setup,{...init,body:JSON.stringify({url:source.replace(site,'https://example.org')})}]]) {
        const p = player();
        await p.run(url,options);
        assert.equal(p.calls.length,1);
    }
});

test('malformed data, backgrounding and canceled transitions do not trigger setup',async () => {
    for (const args of [{csv:''},{csv:'0,1\n20,101'},{csv:'5,2\n1,0'},{csv:'title\n2,10'},{hide:true}]) {
        const p = player(args);
        assert.equal((await p.run()).status,400);
        assert.equal(p.calls.length,2);
    }
    for (const args of [{target:'https://example.org/file'},{cancel:true}]) {
        const p = player(args);
        assert.equal((await p.run()).status,400);
        assert.equal(p.calls.length,3);
    }
});
