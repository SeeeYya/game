import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { setTimeout as sleep } from 'node:timers/promises'

const origin = 'http://127.0.0.1:' + Number(process.argv[2])
const players = []
const latencies = []
let closing = false

async function post(path, body, headers = {}) {
    const response = await fetch(origin + path, {
        method: 'POST',
        redirect: 'error',
        headers: { 'Content-Type': 'application/json', ...headers },
        body: JSON.stringify(body),
    })
    assert.equal(response.status, 200, path)
    return response.json()
}

async function until(condition, description) {
    const deadline = performance.now() + 120_000
    while (!condition()) {
        assert(performance.now() < deadline, '超时：' + description)
        await sleep(10)
    }
}

function choose(round) {
    const { legal, myHand } = round
    if (legal[0].type === 'dingque') {
        const suits = ['WAN', 'TIAO', 'TONG']
        const counts = suits.map((_, i) => myHand.filter(tile => Math.floor(tile / 9) === i).length)
        return legal.find(action => action.suit === suits[counts.indexOf(Math.min(...counts))])
    }
    for (const type of ['hu', 'gang', 'peng', 'pass']) {
        const option = legal.find(action => action.type === type)
        if (option) return option
    }
    return legal[Math.floor(Math.random() * legal.length)]
}

class Player {
    constructor(token) {
        this.socket = new WebSocket(origin.replace('http:', 'ws:') + '/ws?token=' + encodeURIComponent(token))
        this.socket.onmessage = event => this.receive(JSON.parse(event.data))
        this.socket.onclose = () => assert(closing, '压测期间 WebSocket 提前关闭')
        // 收尾时服务端偶尔不回关闭帧就断开，同样会触发 error，此时结果已校验完毕。
        this.socket.onerror = () => assert(closing, 'WebSocket 连接失败')
    }

    send(message) {
        this.socket.send(JSON.stringify(message))
    }

    receive(message) {
        switch (message.type) {
            case 'error':
                throw new Error(JSON.stringify(message.error))
            case 'lobby':
                this.online = message.lobby.onlineCount
                break
            case 'actionResult':
                assert.equal(message.actionId, this.pending.id)
                assert(message.ok, JSON.stringify(message.error))
                latencies.push(performance.now() - this.pending.start)
                this.pending = null
                break
            case 'room':
                this.room = message.room
                if (this.playing) this.act()
                break
        }
    }

    act() {
        const { status, roundNo, round } = this.room
        if (status === 'WAITING' || status === 'BETWEEN_ROUNDS') {
            if (this.readyFor === roundNo) return
            this.readyFor = roundNo
            this.send({ type: 'setReady', ready: true })
        } else if (round?.legal.length && this.decision !== roundNo + '/' + round.decisionId) {
            // 同一响应窗口会收到多次快照，每人只为自己的合法选项提交一次。
            this.decision = roundNo + '/' + round.decisionId
            assert(!this.pending)
            const actionId = randomUUID()
            const action = choose(round)
            this.pending = { id: actionId, start: performance.now() }
            this.send({ type: 'play', actionId, roundNo, decisionId: round.decisionId, action })
        }
    }
}

async function seatTable(group) {
    const [host, ...guests] = group
    host.send({ type: 'createRoom', totalRounds: 8 })
    await until(() => host.room, '创建房间')
    for (const [index, guest] of guests.entries()) {
        guest.send({ type: 'joinRoom', roomId: host.room.roomId, seat: index + 1 })
    }
    await until(() => group.every(p => p.room?.seats.filter(Boolean).length === group.length), '入座')
    return host.room.roomId
}

const { codes } = await post('/api/admin/invites', { count: 10 }, { 'X-Admin-Token': process.env.MJ_ADMIN_TOKEN })
try {
    for (const [i, code] of codes.entries()) {
        const auth = await post('/api/redeem', { code, nickname: '压测' + i, avatar: i % 8 })
        players.push(new Player(auth.token))
    }
    await until(() => players.length === 10 && players.every(p => p.online === 10), '十人上线')
    const tables = [players.slice(0, 4), players.slice(4, 8), players.slice(8)]
    const ids = await Promise.all(tables.map(seatTable))
    assert.equal(new Set(ids).size, 3)
    const active = players.slice(0, 8)
    const start = performance.now()
    for (const player of active) {
        player.playing = true
        player.act()
    }
    await until(() => active.every(p => p.room.status === 'FINISHED' && !p.pending), '两桌各打满八局')
    const seconds = (performance.now() - start) / 1000
    for (const player of active) {
        const { history, match } = player.room
        assert.equal(history.length, 8)
        assert.equal(match.dissolved, false)
        assert(history.every(r => r.net.reduce((a, b) => a + b) === 0))
        assert.deepEqual(match.totals, [0, 1, 2, 3].map(i => history.reduce((sum, r) => sum + r.net[i], 0)))
    }
    assert(tables[2].every(p => p.room.status === 'WAITING' && p.online === 10))
    latencies.sort((a, b) => a - b)
    const middle = Math.floor(latencies.length / 2)
    const median = (latencies[middle] + latencies[Math.ceil(latencies.length / 2) - 1]) / 2
    const p95 = latencies[Math.ceil(latencies.length * 0.95) - 1]
    console.log(`4+4+2, 8+8 rounds in ${seconds.toFixed(2)} s, ${latencies.length} Play ACKs, median ${median.toFixed(3)} ms, p95 ${p95.toFixed(3)} ms`)
} finally {
    closing = true
    for (const p of players) p.socket.close()
}
