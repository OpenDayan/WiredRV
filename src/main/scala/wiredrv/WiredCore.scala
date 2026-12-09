/*
 * Copyright (c) 2026 Institute of Computing Technology, Chinese Academy of Sciences
 * SPDX-License-Identifier: MulanPSL-2.0
 *
 * Dayan is licensed under the Mulan PSL v2.
 * You can use this software according to the terms and conditions of the Mulan PSL v2.
 * You may obtain a copy of Mulan PSL v2 at:
 *
 *     http://license.coscl.org.cn/MulanPSL2
 *
 * THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY KIND,
 * EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO NON-INFRINGEMENT,
 * MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
 * See the Mulan PSL v2 for more details.
 */

package dayan.wiredrv

import chisel3._
import chisel3.util._
import xs.infra.axi._
import dayan.wiredrv.bus._
import dayan.wiredrv.backend._
import dayan.wiredrv.frontend._
import xs.utils.dft.BaseTestBundle
import xs.utils.mbist.MbistInterface
import xs.utils.sram.{SramCtrlBundle, SramHelper}

class WiredCoreIO(implicit p: CoreParams) extends Bundle {
  val inst = Decoupled(new FetchPacket)
  val mem = new AxiBundle(AxiSlvParamsCalc(Seq(
    AxiParams(addrBits = p.addrBits, idBits = 4, dataBits = p.outerBusWidth, hasAtop = true),
    AxiParams(addrBits = p.addrBits, idBits = 4, dataBits = p.outerBusWidth, hasAtop = true),
    AxiParams(addrBits = p.addrBits, idBits = 4, dataBits = p.outerBusWidth, hasAtop = true)
  )))
  val hartId = Input(UInt(p.maxHartIdBits.W))
  val mtip = Input(Bool())
  val msip = Input(Bool())
  val meip = Input(Bool())
  val clusterInterrupt = Input(Bool())
  val debug = Input(Bool())
  val time = Input(Valid(UInt(64.W)))
  val tensorInst = Decoupled(new TensorInst)
  val tensorResp = Flipped(Decoupled(new TensorResp))
  val dft = Input(new BaseTestBundle)
  val ramctl = Input(new SramCtrlBundle)
  val diffCommitValid = Output(Bool())
  val diffCommitPc = Output(UInt(p.addrBits.W))
  val diffCommitInst = Output(UInt(32.W))
  val diffCommitRfWen = Output(Bool())
  val diffCommitRd = Output(UInt(5.W))
  val diffCommitIsLoad = Output(Bool())
  val diffCommitIsStore = Output(Bool())
  val diffCommitIsDelayedWb = Output(Bool())
  val diffDelayedWbValid = Output(Bool())
  val diffDelayedWbRd = Output(UInt(5.W))
  val diffDelayedWbData = Output(UInt(p.xlen.W))
  val diffRf = Output(Vec(32, UInt(p.xlen.W)))
  val diffCsr = Output(new CoreCsrState)
  val diffTrapValid = Output(Bool())
  val diffTrapIsInterrupt = Output(Bool())
  val diffTrapCode = Output(UInt(p.xlen.W))
  val diffTrapPc = Output(UInt(p.addrBits.W))
  val diffTrapInst = Output(UInt(32.W))
  val diffExit = Output(Bool())
  val simUart = Valid(UInt(8.W))
  val frontendPerf = Output(new FrontendPerfCounters)
  val backendPerf = Output(new BackendPerfCounters)
}

class WiredCore(implicit p: CoreParams) extends Module {
  val io = IO(new WiredCoreIO)
  private val innerAxi = AxiParams(addrBits = p.addrBits, idBits = 4, dataBits = p.innerBusWidth)
  private val outerAxi = AxiParams(addrBits = p.addrBits, idBits = 4, dataBits = p.outerBusWidth)

  val frontend = Module(new Frontend)
  val backend = Module(new Backend)
  val imemToAxi = Module(new BusToAxi(p.outerBusWidth))
  val dmemToAxi = Module(new BusToAxi(p.innerBusWidth))
  val dmemAtomicToAxi = Module(new BusToAxi(p.outerBusWidth, hasAtop = true))
  val dmemWidthUp = Module(new AxiNarrowToWide(innerAxi, outerAxi, buffer = 4))
  val xbar = Module(new WiredAxiXbar(Seq(outerAxi, outerAxi, outerAxi.copy(hasAtop = true))))

  private val sramBroadcast = SramHelper.genBroadCastBundleTop()
  sramBroadcast := io.dft.toSramBroadCastBundle
  private val sramCtrl = SramHelper.genSramCtrlBundleTop()
  sramCtrl := io.ramctl
  private val mbistInterface = MbistInterface("WiredRV", sramBroadcast, enable = true)

  backend.io.inst <> frontend.io.inst
  backend.io.hartId := io.hartId
  backend.io.mtip := io.mtip
  backend.io.msip := io.msip
  backend.io.meip := io.meip || io.clusterInterrupt
  backend.io.debug := io.debug
  backend.io.time := io.time
  io.tensorInst <> backend.io.tensorInst
  backend.io.tensorResp <> io.tensorResp
  frontend.io.redirects := backend.io.redirects
  frontend.io.branchUpdate := backend.io.branchUpdate
  frontend.io.ifencei := backend.io.ifencei

  io.inst.valid := backend.io.commit.valid
  io.inst.bits := backend.io.commit.bits
  backend.io.commit.ready := io.inst.ready
  io.diffCommitValid := backend.io.diffCommitValid
  io.diffCommitPc := backend.io.diffCommitPc
  io.diffCommitInst := backend.io.diffCommitInst
  io.diffCommitRfWen := backend.io.diffCommitRfWen
  io.diffCommitRd := backend.io.diffCommitRd
  io.diffCommitIsLoad := backend.io.diffCommitIsLoad
  io.diffCommitIsStore := backend.io.diffCommitIsStore
  io.diffCommitIsDelayedWb := backend.io.diffCommitIsDelayedWb
  io.diffDelayedWbValid := backend.io.diffDelayedWbValid
  io.diffDelayedWbRd := backend.io.diffDelayedWbRd
  io.diffDelayedWbData := backend.io.diffDelayedWbData
  io.diffRf := backend.io.diffRf
  io.diffCsr := backend.io.diffCsr
  io.diffTrapValid := backend.io.diffTrapValid
  io.diffTrapIsInterrupt := backend.io.diffTrapIsInterrupt
  io.diffTrapCode := backend.io.diffTrapCode
  io.diffTrapPc := backend.io.diffTrapPc
  io.diffTrapInst := backend.io.diffTrapInst
  io.diffExit := backend.io.diffExit
  io.simUart := backend.io.simUart
  io.frontendPerf := frontend.io.perf
  io.backendPerf := backend.io.perf

  imemToAxi.io.in <> frontend.io.bus
  dmemToAxi.io.in <> backend.io.bus
  dmemAtomicToAxi.io.in <> backend.io.atomicBus
  dmemWidthUp.io.mst <> dmemToAxi.io.out

  xbar.io.upstream(0) <> imemToAxi.io.out
  xbar.io.upstream(1) <> dmemWidthUp.io.slv
  xbar.io.upstream(2) <> dmemAtomicToAxi.io.out
  io.mem <> xbar.io.downstream.head
}
